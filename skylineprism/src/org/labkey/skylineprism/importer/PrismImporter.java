/*
 * Copyright (c) 2026 LabKey Corporation
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.labkey.skylineprism.importer;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.json.JSONObject;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import org.labkey.api.collections.CaseInsensitiveHashMap;
import org.labkey.api.data.Container;
import org.labkey.api.data.ContainerManager;
import org.labkey.api.data.TableSelector;
import org.labkey.api.module.ModuleLoader;
import org.labkey.api.util.FileUtil;
import org.labkey.api.util.JunitUtil;
import org.labkey.api.util.TestContext;
import org.labkey.api.util.logging.LogHelper;
import org.labkey.skylineprism.SkylinePrismModule;
import org.labkey.skylineprism.SkylinePrismSchema;
import org.labkey.api.data.DbSchema;
import org.labkey.api.data.DbScope;
import org.labkey.api.data.JdbcType;
import org.labkey.api.data.Parameter;
import org.labkey.api.data.SQLFragment;
import org.labkey.api.data.SqlExecutor;
import org.labkey.api.data.SqlSelector;
import org.labkey.api.data.Table;
import org.labkey.api.data.TableInfo;
import org.labkey.api.security.User;
import org.labkey.skylineprism.SkylinePrismManager;
import org.labkey.skylineprism.importer.PrismOutputParser.RunInfo;
import org.proteowizard.skylineprism.PrismQuant;
import org.proteowizard.skylineprism.PrismRun;
import org.proteowizard.skylineprism.SkylinePrism;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Copies the results in a Skyline-PRISM output directory to the skylineprism tables, in one transaction. The samples,
 * the protein groups, the abundances and the differential result are read with the SkylinePrism library, which is
 * Skyline-PRISM's own reader. parameters.json, panorama.json and quant_parameters.json are read here, because the pages
 * display values from their text.
 * <p>
 * An output directory is one AnalysisRun, found again by its path in the folder's file root. Skyline-PRISM keeps only
 * the latest contrast in the quant directory, so a second import of a directory adds or replaces that one contrast and
 * keeps the others. The others are deleted when processing_date in parameters.json has changed, because they were
 * computed from the earlier run of the pipeline.
 */
public class PrismImporter
{
    public static final String PARAMETERS_JSON = "parameters.json";
    private static final String PANORAMA_JSON = "panorama.json";
    private static final String SAMPLE_METADATA_CSV = "sample_metadata.csv";
    private static final String PROTEIN_GROUPS_CSV = "protein_groups.csv";
    private static final String CORRECTED_PROTEINS_PARQUET = "corrected_proteins.parquet";
    private static final String QUANT_DIRECTORY = "quant";
    private static final String QUANT_PARAMETERS_JSON = "quant_parameters.json";

    private static final String NOT_AVAILABLE = "NA";
    private static final String LIST_SEPARATOR = ";";
    private static final String HEADER_LINE_PREFIX = "# ";
    private static final Set<String> SAMPLE_FIXED_COLUMNS = Set.of("sample", "sample_type", "batch", "acquired_time", "run_order");
    private static final int SAMPLE_VALUE_BATCH_SIZE = 5000;

    /** One sample of the run. The annotations are the metadata columns after the fixed ones, in file order. */
    private record SampleInfo(@NotNull String prismSampleId, @NotNull String replicateName, @Nullable String sourceDocument,
                              @Nullable String sampleType, @Nullable String batch, @Nullable Timestamp acquiredTime,
                              @Nullable Integer runOrder, @NotNull Map<String, String> annotations) {}

    /** The abundance of each feature in each sample. values has one row per feature and one column per sample. */
    private record Abundances(@NotNull List<String> featureIds, @NotNull List<String> sampleIds, double[][] values) {}

    /** The differential result in the quant directory. roles has the role of each sample of abundances in the contrast. */
    private record ContrastInfo(@NotNull String name, @Nullable String featureLevel, @Nullable String design, @Nullable String testMethod,
                                @Nullable String prior, @Nullable String correction, @Nullable String hitRule, @Nullable String json,
                                @NotNull List<String> headerLines, @NotNull List<PrismQuant.Row> rows,
                                @NotNull List<PrismQuant.EnrichmentTerm> terms, @NotNull PrismQuant.Role[] roles,
                                @NotNull Abundances abundances) {}

    private final Container _container;
    private final User _user;
    private final Logger _log;
    private final DbSchema _schema = SkylinePrismManager.getSchema();

    public PrismImporter(@NotNull Container container, @NotNull User user, @NotNull Logger log)
    {
        _container = container;
        _user = user;
        _log = log;
    }

    /**
     * @param directory the Skyline-PRISM output directory
     * @param filePath the path of the directory relative to the folder's file root, with / as the separator
     * @return the Id of the AnalysisRun row
     * @throws FileNotFoundException if the directory has no parameters.json
     * @throws SkylinePrism.PrismException if the library cannot read the directory
     */
    public int importDirectory(@NotNull Path directory, @NotNull String filePath) throws IOException, SQLException
    {
        Path parametersFile = directory.resolve(PARAMETERS_JSON);
        if (!Files.isRegularFile(parametersFile))
        {
            throw new FileNotFoundException(PARAMETERS_JSON + " was not found in " + filePath);
        }
        RunInfo run = PrismOutputParser.parseParameters(Files.readString(parametersFile));
        _log.info("Skyline-PRISM version {}, processed {}", run.prismVersion(), run.processingDate());

        Path panoramaFile = optionalFile(directory, PANORAMA_JSON);
        String publishId = panoramaFile == null ? null : PrismOutputParser.parsePublishId(Files.readString(panoramaFile));

        List<SampleInfo> samples;
        List<PrismRun.ProteinGroup> groups;
        Abundances abundances;
        ContrastInfo contrast = null;
        try (PrismRun prismRun = PrismRun.open(directory, PrismRun.Level.PROTEIN))
        {
            _log.info("Reading {} with the SkylinePrism library, version {}", directory.getFileName(), SkylinePrism.getVersion());
            samples = readSamples(prismRun);
            groups = prismRun.getProteinGroups();
            abundances = readAbundances(prismRun);
            if (prismRun.getQuantNames().contains(QUANT_DIRECTORY))
            {
                contrast = readContrast(directory, prismRun, abundances);
            }
            else
            {
                _log.info("No contrast was imported. The directory has no differential result in a {} directory.", QUANT_DIRECTORY);
            }
        }

        try (DbScope.Transaction transaction = _schema.getScope().ensureTransaction())
        {
            // Two jobs for the same directory would both find no AnalysisRun row and both insert one. The lock is held until the transaction ends.
            new SqlExecutor(_schema).execute("SELECT pg_advisory_xact_lock(hashtext(?))", _container.getId() + "/" + filePath);
            int runId = saveRun(run, directory.getFileName().toString(), filePath, publishId);
            saveInputs(runId, run.sourceFiles());
            Map<String, Integer> sampleIds = saveSamples(runId, samples);
            saveProteinGroups(runId, groups);
            saveProteinAbundances(runId, abundances, sampleIds);
            if (contrast != null)
            {
                saveContrast(runId, contrast, sampleIds);
            }
            transaction.commit();
            return runId;
        }
    }

    /** @throws IllegalArgumentException if a sample id is in the run more than once */
    private static List<SampleInfo> readSamples(PrismRun prismRun) throws IOException
    {
        List<String> columns = prismRun.getMetadataColumns();
        Map<String, List<String>> values = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++)
        {
            values.put(columns.get(i), prismRun.getMetadataValues(i));
        }
        List<String> annotationColumns = columns.stream().filter(c -> !SAMPLE_FIXED_COLUMNS.contains(c)).toList();

        List<SampleInfo> samples = new ArrayList<>();
        Set<String> sampleIds = new HashSet<>();
        List<PrismRun.Sample> prismSamples = prismRun.getSamples();
        for (int i = 0; i < prismSamples.size(); i++)
        {
            PrismRun.Sample sample = prismSamples.get(i);
            if (!sampleIds.add(sample.sampleId()))
            {
                throw new IllegalArgumentException(SAMPLE_METADATA_CSV + " has the sample_id '" + sample.sampleId() + "' more than once");
            }
            Map<String, String> annotations = new LinkedHashMap<>();
            for (String column : annotationColumns)
            {
                String value = StringUtils.trimToNull(values.get(column).get(i));
                if (value != null)
                {
                    annotations.put(column, value);
                }
            }
            samples.add(new SampleInfo(sample.sampleId(), sample.replicate(), StringUtils.trimToNull(sample.document()),
                    metadataValue(values, "sample_type", i), metadataValue(values, "batch", i),
                    PrismOutputParser.parseLocalDateTime(metadataValue(values, "acquired_time", i)),
                    PrismOutputParser.parseInteger(metadataValue(values, "run_order", i)), annotations));
        }
        return samples;
    }

    private static @Nullable String metadataValue(Map<String, List<String>> values, String column, int sampleIndex)
    {
        List<String> columnValues = values.get(column);
        return columnValues == null ? null : StringUtils.trimToNull(columnValues.get(sampleIndex));
    }

    private static Abundances readAbundances(PrismRun prismRun) throws IOException
    {
        List<String> featureIds = prismRun.getFeatures().stream().map(PrismRun.Feature::featureId).toList();
        List<String> sampleIds = prismRun.getSamples().stream().map(PrismRun.Sample::sampleId).toList();
        return new Abundances(featureIds, sampleIds, prismRun.getAbundances());
    }

    private ContrastInfo readContrast(Path directory, PrismRun proteinRun, Abundances proteinAbundances) throws IOException
    {
        try (PrismQuant quant = proteinRun.openQuant(QUANT_DIRECTORY))
        {
            return readContrast(directory, quant, proteinAbundances);
        }
        catch (SkylinePrism.PrismException proteinLevelError)
        {
            // The library opens a result only from a run at the level the result was made from, and the level is not known before it opens.
            try (PrismRun peptideRun = PrismRun.open(directory, PrismRun.Level.PEPTIDE);
                 PrismQuant quant = peptideRun.openQuant(QUANT_DIRECTORY))
            {
                return readContrast(directory, quant, readAbundances(peptideRun));
            }
            catch (SkylinePrism.PrismException peptideLevelError)
            {
                proteinLevelError.addSuppressed(peptideLevelError);
                throw proteinLevelError;
            }
        }
    }

    private ContrastInfo readContrast(Path directory, PrismQuant quant, Abundances abundances) throws IOException
    {
        Path parametersFile = optionalFile(directory.resolve(QUANT_DIRECTORY), QUANT_PARAMETERS_JSON);
        // prior_used is the prior that ran. It differs from prior when the requested one could not be fitted.
        String priorUsed = StringUtils.trimToNull(quant.getPriorUsed());
        List<String> headerLines = quant.getHeaderLines().stream().map(line -> HEADER_LINE_PREFIX + line).toList();
        return new ContrastInfo(quant.getContrast(), StringUtils.trimToNull(quant.getLevel()), StringUtils.trimToNull(quant.getDesignName()),
                StringUtils.trimToNull(quant.getTest()), priorUsed != null ? priorUsed : StringUtils.trimToNull(quant.getPrior()),
                StringUtils.trimToNull(quant.getCorrection()), StringUtils.trimToNull(quant.getHitRule()),
                parametersFile == null ? null : Files.readString(parametersFile), headerLines, quant.getRows(),
                quant.hasEnrichment() ? quant.getEnrichmentTerms() : List.of(), quant.getSampleDesign().roles(), abundances);
    }

    private int saveRun(RunInfo run, String name, String filePath, @Nullable String publishId)
    {
        TableInfo table = SkylinePrismManager.getTableInfoAnalysisRun();
        Map<String, Object> row = new CaseInsensitiveHashMap<>();
        row.put("Name", name);
        row.put("FilePath", filePath);
        row.put("PublishId", publishId);
        row.put("PrismVersion", run.prismVersion());
        row.put("ProcessingDate", run.processingDate());
        row.put("Host", run.host());
        row.put("Parameters", run.json());
        row.put("SampleCount", run.sampleCount());
        row.put("PeptideCount", run.peptideCount());
        row.put("ProteinCount", run.proteinCount());
        row.put("ProteinGroupCount", run.proteinGroupCount());

        Integer runId = selectRunId(filePath);
        if (runId == null)
        {
            row.put("Container", _container.getId());
            Table.insert(_user, table, row);
            runId = Objects.requireNonNull(selectRunId(filePath));
            _log.info("Added analysis run '{}' for {}", name, filePath);
            return runId;
        }

        // Compared as text, because a TIMESTAMP column does not keep the time zone of the value.
        String savedParameters = new SqlSelector(_schema, "SELECT Parameters FROM " + table.getSelectName() + " WHERE Id = ?", runId)
                .getObject(String.class);
        String savedDate = savedParameters == null ? null : PrismOutputParser.parseParameters(savedParameters).processingDateText();
        if (!Objects.equals(savedDate, run.processingDateText()))
        {
            int deleted = new SqlExecutor(_schema).execute("DELETE FROM " + SkylinePrismManager.getTableInfoContrast().getSelectName()
                    + " WHERE AnalysisRunId = ?", runId);
            _log.info("The processing date changed from {} to {}. Deleted {} contrasts of the earlier run.",
                    savedDate, run.processingDateText(), deleted);
        }
        Table.update(_user, table, row, runId);
        _log.info("Updated analysis run '{}' for {}", name, filePath);
        return runId;
    }

    private @Nullable Integer selectRunId(String filePath)
    {
        return new SqlSelector(_schema, "SELECT Id FROM " + SkylinePrismManager.getTableInfoAnalysisRun().getSelectName()
                + " WHERE Container = ? AND FilePath = ?", _container.getId(), filePath).getObject(Integer.class);
    }

    private void saveInputs(int runId, List<String> sourceFiles) throws SQLException
    {
        String table = SkylinePrismManager.getTableInfoAnalysisInput().getSelectName();
        new SqlExecutor(_schema).execute("DELETE FROM " + table + " WHERE AnalysisRunId = ?", runId);
        List<List<Object>> rows = new ArrayList<>();
        for (String sourceFile : sourceFiles)
        {
            rows.add(Arrays.asList(runId, sourceFile, PrismOutputParser.getDocumentName(sourceFile)));
        }
        Table.batchExecute(_schema, "INSERT INTO " + table + " (AnalysisRunId, SourceFile, DocumentName) VALUES (?, ?, ?)", rows);
    }

    /**
     * Makes the run's Sample rows match the samples of the run. A sample that is already saved keeps its row, so the
     * SampleValue rows of the contrasts imported earlier still reference it.
     * @return the Id of each Sample row by Skyline-PRISM sample id
     */
    private Map<String, Integer> saveSamples(int runId, List<SampleInfo> samples) throws SQLException
    {
        String table = SkylinePrismManager.getTableInfoSample().getSelectName();
        Map<String, Integer> savedIds = selectSampleIds(runId);
        List<List<Object>> inserts = new ArrayList<>();
        List<List<Object>> updates = new ArrayList<>();
        for (SampleInfo sample : samples)
        {
            Integer id = savedIds.remove(sample.prismSampleId());
            if (id == null)
            {
                inserts.add(Arrays.asList(runId, sample.prismSampleId(), sample.replicateName(), sample.sourceDocument(),
                        sample.sampleType(), sample.batch(), timestamp(sample.acquiredTime()), integer(sample.runOrder())));
            }
            else
            {
                updates.add(Arrays.asList(sample.replicateName(), sample.sourceDocument(), sample.sampleType(), sample.batch(),
                        timestamp(sample.acquiredTime()), integer(sample.runOrder()), id));
            }
        }
        Table.batchExecute(_schema, "INSERT INTO " + table
                + " (AnalysisRunId, PrismSampleId, ReplicateName, SourceDocument, SampleType, Batch, AcquiredTime, RunOrder)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)", inserts);
        Table.batchExecute(_schema, "UPDATE " + table
                + " SET ReplicateName = ?, SourceDocument = ?, SampleType = ?, Batch = ?, AcquiredTime = ?, RunOrder = ? WHERE Id = ?", updates);
        // What is left in savedIds is no longer in the file.
        List<List<Object>> deletes = savedIds.values().stream().map(id -> Collections.<Object>singletonList(id)).toList();
        Table.batchExecute(_schema, "DELETE FROM " + table + " WHERE Id = ?", deletes);

        Map<String, Integer> sampleIds = selectSampleIds(runId);
        String annotationTable = SkylinePrismManager.getTableInfoSampleAnnotation().getSelectName();
        new SqlExecutor(_schema).execute("DELETE FROM " + annotationTable + " WHERE SampleId IN (SELECT Id FROM " + table
                + " WHERE AnalysisRunId = ?)", runId);
        List<List<Object>> annotations = new ArrayList<>();
        for (SampleInfo sample : samples)
        {
            Integer sampleId = sampleIds.get(sample.prismSampleId());
            sample.annotations().forEach((name, value) -> annotations.add(Arrays.asList(sampleId, name, value)));
        }
        Table.batchExecute(_schema, "INSERT INTO " + annotationTable + " (SampleId, Name, Value) VALUES (?, ?, ?)", annotations);

        _log.info("Samples: {} added, {} updated, {} removed. {} annotation values.", inserts.size(), updates.size(), deletes.size(),
                annotations.size());
        return sampleIds;
    }

    private Map<String, Integer> selectSampleIds(int runId)
    {
        return new SqlSelector(_schema, "SELECT PrismSampleId, Id FROM " + SkylinePrismManager.getTableInfoSample().getSelectName()
                + " WHERE AnalysisRunId = ?", runId).getValueMap();
    }

    /** @throws IllegalArgumentException if a group id is in the run more than once */
    private void saveProteinGroups(int runId, List<PrismRun.ProteinGroup> groups) throws SQLException
    {
        String table = SkylinePrismManager.getTableInfoProteinGroup().getSelectName();
        new SqlExecutor(_schema).execute("DELETE FROM " + table + " WHERE AnalysisRunId = ?", runId);
        List<List<Object>> rows = new ArrayList<>();
        Set<String> groupIds = new HashSet<>();
        for (PrismRun.ProteinGroup group : groups)
        {
            if (!groupIds.add(group.groupId()))
            {
                throw new IllegalArgumentException(PROTEIN_GROUPS_CSV + " has the GroupID '" + group.groupId() + "' more than once");
            }
            // The library has no value for the NAllMappedPeptides column of the file.
            rows.add(Arrays.asList(runId, group.groupId(), text(group.leadingProtein()), text(group.leadingUniProtId()),
                    text(group.leadingGeneName()), text(group.leadingName()), text(group.leadingDescription()),
                    joined(group.memberProteins()), joined(group.subsumedProteins()), group.peptideCount(),
                    group.uniquePeptideCount(), group.razorPeptideCount(), integer(null)));
        }
        Table.batchExecute(_schema, "INSERT INTO " + table
                + " (AnalysisRunId, PrismGroupId, LeadingProtein, LeadingAccession, LeadingGene, LeadingName, LeadingDescription,"
                + " MemberProteins, SubsumedProteins, PeptideCount, UniquePeptideCount, RazorPeptideCount, AllMappedPeptideCount)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", rows);
        _log.info("Protein groups: {}", rows.size());
    }

    /**
     * Saves the protein matrix as one row per value. saveProteinGroups has already deleted the ProteinAbundance rows of
     * the earlier import, with the ProteinGroup rows that they reference.
     */
    private void saveProteinAbundances(int runId, Abundances abundances, Map<String, Integer> sampleIds) throws SQLException
    {
        String sql = "INSERT INTO " + SkylinePrismManager.getTableInfoProteinAbundance().getSelectName()
                + " (ProteinGroupId, SampleId, Value) VALUES (?, ?, ?)";
        Map<String, Integer> groupIds = new SqlSelector(_schema, "SELECT PrismGroupId, Id FROM "
                + SkylinePrismManager.getTableInfoProteinGroup().getSelectName() + " WHERE AnalysisRunId = ?", runId).getValueMap();
        Integer[] columnSampleIds = abundances.sampleIds().stream().map(sampleIds::get).toArray(Integer[]::new);

        List<List<Object>> values = new ArrayList<>();
        int valueCount = 0;
        int groupCount = 0;
        int skippedGroups = 0;
        for (int f = 0; f < abundances.featureIds().size(); f++)
        {
            Integer groupId = groupIds.get(abundances.featureIds().get(f));
            if (groupId == null)
            {
                skippedGroups++;
                continue;
            }
            groupCount++;
            double[] row = abundances.values()[f];
            for (int s = 0; s < columnSampleIds.length; s++)
            {
                if (columnSampleIds[s] != null && !Double.isNaN(row[s]))
                {
                    values.add(Arrays.asList(groupId, columnSampleIds[s], row[s]));
                }
            }
            if (values.size() >= SAMPLE_VALUE_BATCH_SIZE)
            {
                Table.batchExecute(_schema, sql, values);
                valueCount += values.size();
                values.clear();
            }
        }
        Table.batchExecute(_schema, sql, values);
        valueCount += values.size();
        _log.info("Protein abundances: {} for {} protein groups and {} samples", valueCount, groupCount, columnSampleIds.length);
        if (skippedGroups > 0)
        {
            _log.warn("Skipped the abundances of {} protein groups. They are not in the protein groups of the run.", skippedGroups);
        }
    }

    private void saveContrast(int runId, ContrastInfo contrast, Map<String, Integer> sampleIds) throws SQLException
    {
        TableInfo table = SkylinePrismManager.getTableInfoContrast();
        Integer savedId = selectContrastId(runId, contrast);
        if (savedId != null)
        {
            // The rows of the other tables that reference the contrast are deleted with it.
            new SqlExecutor(_schema).execute("DELETE FROM " + table.getSelectName() + " WHERE Id = ?", savedId);
            _log.info("Replacing contrast '{}' (level {})", contrast.name(), contrast.featureLevel());
        }
        else
        {
            _log.info("Adding contrast '{}' (level {})", contrast.name(), contrast.featureLevel());
        }

        Map<String, Object> row = new CaseInsensitiveHashMap<>();
        row.put("AnalysisRunId", runId);
        row.put("Name", contrast.name());
        row.put("FeatureLevel", contrast.featureLevel());
        row.put("Design", contrast.design());
        row.put("TestMethod", contrast.testMethod());
        row.put("Prior", contrast.prior());
        row.put("Correction", contrast.correction());
        row.put("HitRule", contrast.hitRule());
        row.put("Parameters", contrast.json());
        row.put("HeaderLines", String.join("\n", contrast.headerLines()));
        row.put("TestedCount", contrast.rows().size());
        Table.insert(_user, table, row);
        int contrastId = Objects.requireNonNull(selectContrastId(runId, contrast));

        String resultTable = SkylinePrismManager.getTableInfoDifferentialResult().getSelectName();
        List<List<Object>> results = new ArrayList<>();
        for (PrismQuant.Row result : contrast.rows())
        {
            results.add(Arrays.asList(contrastId, result.featureId(), text(result.label()), text(result.gene()), text(result.protein()),
                    text(result.accession()), number(result.log2fc()), number(result.fc()), number(result.aveExpr()),
                    number(result.statistic()), number(result.pValue()), number(result.adjPValue()), number(result.meanA()),
                    number(result.meanB())));
        }
        Table.batchExecute(_schema, "INSERT INTO " + resultTable
                + " (ContrastId, FeatureId, Label, Gene, Protein, Accession, Log2Fc, Fc, AveExpr, Statistic, PValue, AdjPValue, MeanA, MeanB)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", results);
        _log.info("Differential results: {}", results.size());

        Map<String, Integer> resultIds = new SqlSelector(_schema, "SELECT FeatureId, Id FROM " + resultTable
                + " WHERE ContrastId = ?", contrastId).getValueMap();
        saveSampleValues(contrast, resultIds, sampleIds);
        saveEnrichmentTerms(contrastId, contrast.terms());
    }

    /** A contrast is the same one when its name and its feature level match. The name does not include the level. */
    private @Nullable Integer selectContrastId(int runId, ContrastInfo contrast)
    {
        return new SqlSelector(_schema, "SELECT Id FROM " + SkylinePrismManager.getTableInfoContrast().getSelectName()
                + " WHERE AnalysisRunId = ? AND Name = ? AND FeatureLevel IS NOT DISTINCT FROM ?",
                runId, contrast.name(), contrast.featureLevel()).getObject(Integer.class);
    }

    /**
     * Saves the abundance of each tested feature in each sample of the two groups, one row per value. A trend has
     * no sample in either group, so it has no rows.
     */
    private void saveSampleValues(ContrastInfo contrast, Map<String, Integer> resultIds, Map<String, Integer> sampleIds) throws SQLException
    {
        Abundances abundances = contrast.abundances();
        PrismQuant.Role[] roles = contrast.roles();
        if (roles.length != abundances.sampleIds().size())
        {
            throw new IllegalArgumentException("The differential result has a role for " + roles.length + " samples and the run has "
                    + abundances.sampleIds().size() + " samples");
        }
        // The Sample row of each sample in group A or group B. null for every other sample.
        Integer[] columnSampleIds = new Integer[roles.length];
        int sampleColumns = 0;
        for (int s = 0; s < roles.length; s++)
        {
            if (roles[s] == PrismQuant.Role.A || roles[s] == PrismQuant.Role.B)
            {
                columnSampleIds[s] = sampleIds.get(abundances.sampleIds().get(s));
                sampleColumns++;
            }
        }
        if (sampleColumns == 0)
        {
            return;
        }

        String sql = "INSERT INTO " + SkylinePrismManager.getTableInfoSampleValue().getSelectName()
                + " (DifferentialResultId, SampleId, Value) VALUES (?, ?, ?)";
        List<List<Object>> values = new ArrayList<>();
        int valueCount = 0;
        int featureCount = 0;
        for (int f = 0; f < abundances.featureIds().size(); f++)
        {
            Integer resultId = resultIds.get(abundances.featureIds().get(f));
            if (resultId == null)
            {
                continue;
            }
            featureCount++;
            double[] row = abundances.values()[f];
            for (int s = 0; s < columnSampleIds.length; s++)
            {
                if (columnSampleIds[s] != null && !Double.isNaN(row[s]))
                {
                    values.add(Arrays.asList(resultId, columnSampleIds[s], row[s]));
                }
            }
            if (values.size() >= SAMPLE_VALUE_BATCH_SIZE)
            {
                Table.batchExecute(_schema, sql, values);
                valueCount += values.size();
                values.clear();
            }
        }
        Table.batchExecute(_schema, sql, values);
        valueCount += values.size();
        _log.info("Sample values: {} for {} features and {} samples", valueCount, featureCount, sampleColumns);
    }

    private void saveEnrichmentTerms(int contrastId, List<PrismQuant.EnrichmentTerm> terms) throws SQLException
    {
        List<List<Object>> rows = new ArrayList<>();
        for (PrismQuant.EnrichmentTerm term : terms)
        {
            // The direction column of enrichment_terms.csv has up or down, and the file has no such column when the terms are pooled.
            String direction = term.direction() == PrismQuant.Direction.POOLED ? null : term.direction().name().toLowerCase(Locale.ROOT);
            rows.add(Arrays.asList(contrastId, direction, term.source(), term.termId(), term.termName(), number(term.pValue()),
                    number(term.foldEnrichment()), term.intersectionSize(), joined(term.genes())));
        }
        Table.batchExecute(_schema, "INSERT INTO " + SkylinePrismManager.getTableInfoEnrichmentTerm().getSelectName()
                + " (ContrastId, Direction, Source, TermId, TermName, PValue, FoldEnrichment, IntersectionSize, Genes)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", rows);
        _log.info("Enrichment terms: {}", rows.size());
    }

    /** @return the file, or null if the directory does not have one. A missing file is named in the log. */
    private @Nullable Path optionalFile(Path directory, String name)
    {
        Path file = directory.resolve(name);
        if (Files.isRegularFile(file))
        {
            return file;
        }
        _log.info("{} was not found in {}", name, directory.getFileName());
        return null;
    }

    /** The library returns NA for an unknown protein group field and an empty value for an unknown gene in a result row. Both become null. */
    private static @Nullable String text(@Nullable String value)
    {
        String trimmed = StringUtils.trimToNull(value);
        return NOT_AVAILABLE.equals(trimmed) ? null : trimmed;
    }

    /** @return the values joined with a semicolon, or null for no values */
    private static @Nullable String joined(List<String> values)
    {
        return values.isEmpty() ? null : String.join(LIST_SEPARATOR, values);
    }

    // Table.batchExecute binds a plain null as VARCHAR, which PostgreSQL rejects for a number or timestamp column.
    // These wrap a null value with the column's type.

    private static Object number(double value)
    {
        return !Double.isNaN(value) ? value : new Parameter.TypedValue(null, JdbcType.DOUBLE);
    }

    private static Object integer(@Nullable Integer value)
    {
        return value != null ? value : new Parameter.TypedValue(null, JdbcType.INTEGER);
    }

    private static Object timestamp(@Nullable Timestamp value)
    {
        return value != null ? value : new Parameter.TypedValue(null, JdbcType.TIMESTAMP);
    }

    /** Guards a second import of a directory and the folder filter of every skylineprism query table. */
    public static class IntegrationTestCase extends Assert
    {
        private static final Logger LOG = LogHelper.getLogger(IntegrationTestCase.class, "Skyline-PRISM import test");
        private static final String SAMPLE_DATA = "SkylinePrism/Cohort-Output";
        private static final String TWO_GROUP_QUANT = "quant-Treated-vs-Control";
        private static final String TREND_QUANT = "quant-trend-over-Week";
        private static final String DIRECTORY = "Cohort-Output";

        private static Container _folderA;
        private static Container _folderB;
        private static Path _tempDirectory;
        private static Path _directory;

        @BeforeClass
        public static void setUp() throws IOException
        {
            User user = TestContext.get().getUser();
            Container parent = JunitUtil.getTestContainer();
            deleteFolders(parent, user);
            _folderA = ContainerManager.ensureContainer(parent, "SkylinePrismImporterTestA", user);
            _folderB = ContainerManager.ensureContainer(parent, "SkylinePrismImporterTestB", user);

            Path sampleData = JunitUtil.getSampleData(ModuleLoader.getInstance().getModule(SkylinePrismModule.class), SAMPLE_DATA).toPath();
            _tempDirectory = FileUtil.createTempDirectory("skylineprism");
            _directory = Files.createDirectory(_tempDirectory.resolve(DIRECTORY));
            for (String file : List.of(PARAMETERS_JSON, SAMPLE_METADATA_CSV, PROTEIN_GROUPS_CSV, CORRECTED_PROTEINS_PARQUET))
            {
                Files.copy(sampleData.resolve(file), _directory.resolve(file));
            }
            Files.createDirectory(_directory.resolve(QUANT_DIRECTORY));
            copyQuant(sampleData.resolve(TWO_GROUP_QUANT));
        }

        @AfterClass
        public static void tearDown() throws IOException
        {
            deleteFolders(JunitUtil.getTestContainer(), TestContext.get().getUser());
            if (_tempDirectory != null)
            {
                FileUtil.deleteDir(_tempDirectory);
            }
        }

        @Test
        public void testReimportAndFolderFilter() throws Exception
        {
            Path sampleData = JunitUtil.getSampleData(ModuleLoader.getInstance().getModule(SkylinePrismModule.class), SAMPLE_DATA).toPath();

            importInto(_folderA);
            Map<String, Long> countsA = counts(_folderA);
            assertEquals("A folder with no import should have no rows in any table", 0L,
                    counts(_folderB).values().stream().mapToLong(Long::longValue).sum());
            assertEquals("The import should add 1 analysis run", Long.valueOf(1), countsA.get(SkylinePrismSchema.TABLE_ANALYSIS_RUN));
            assertEquals("The import should add a sample for each row of sample_metadata.csv", Long.valueOf(192), countsA.get(SkylinePrismSchema.TABLE_SAMPLE));
            assertEquals("The import should add 1 contrast", Long.valueOf(1), countsA.get(SkylinePrismSchema.TABLE_CONTRAST));
            assertEquals("The import should add a result for each row of differential.csv", Long.valueOf(51), countsA.get(SkylinePrismSchema.TABLE_DIFFERENTIAL_RESULT));
            assertEquals("Each of the 51 features should have a value for each of the 160 samples in the contrast",
                    Long.valueOf(51 * 160), countsA.get(SkylinePrismSchema.TABLE_SAMPLE_VALUE));
            assertEquals("Each of the 51 protein groups should have an abundance for each of the 192 samples",
                    Long.valueOf(51 * 192), countsA.get(SkylinePrismSchema.TABLE_PROTEIN_ABUNDANCE));

            importInto(_folderB);
            assertEquals("A second folder should see only its own rows, the same number as the first", countsA, counts(_folderB));
            assertEquals("An import into the second folder should not change the first", countsA, counts(_folderA));

            copyQuant(sampleData.resolve(TREND_QUANT));
            importInto(_folderA);
            Map<String, Long> afterTrend = counts(_folderA);
            assertEquals("A new contrast should be added next to the first one", Long.valueOf(2), afterTrend.get(SkylinePrismSchema.TABLE_CONTRAST));
            assertEquals("The trend contrast should add 51 more results", Long.valueOf(102), afterTrend.get(SkylinePrismSchema.TABLE_DIFFERENTIAL_RESULT));
            assertEquals("The differential_values.csv left by the two-group contrast should not be imported for the trend",
                    countsA.get(SkylinePrismSchema.TABLE_SAMPLE_VALUE), afterTrend.get(SkylinePrismSchema.TABLE_SAMPLE_VALUE));

            importInto(_folderA);
            assertEquals("Importing the same contrast again should replace it", afterTrend, counts(_folderA));

            Path parameters = _directory.resolve(PARAMETERS_JSON);
            JSONObject json = new JSONObject(Files.readString(parameters));
            json.put("processing_date", "2030-01-01T00:00:00Z");
            Files.writeString(parameters, json.toString());
            importInto(_folderA);
            Map<String, Long> afterRerun = counts(_folderA);
            assertEquals("A changed processing_date should leave only the contrast that is in quant",
                    Long.valueOf(1), afterRerun.get(SkylinePrismSchema.TABLE_CONTRAST));
            assertEquals("The per-sample values of the deleted two-group contrast should be gone", Long.valueOf(0),
                    afterRerun.get(SkylinePrismSchema.TABLE_SAMPLE_VALUE));
            assertEquals("The samples should be kept", countsA.get(SkylinePrismSchema.TABLE_SAMPLE), afterRerun.get(SkylinePrismSchema.TABLE_SAMPLE));
            assertEquals("The protein abundances should be replaced, not added to", countsA.get(SkylinePrismSchema.TABLE_PROTEIN_ABUNDANCE),
                    afterRerun.get(SkylinePrismSchema.TABLE_PROTEIN_ABUNDANCE));
            assertEquals("The other folder should not change", countsA, counts(_folderB));
        }

        private static void copyQuant(Path quantSource) throws IOException
        {
            try (var files = Files.list(quantSource))
            {
                for (Path file : files.toList())
                {
                    Files.copy(file, _directory.resolve(QUANT_DIRECTORY).resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }

        private static void importInto(Container container) throws IOException, SQLException
        {
            new PrismImporter(container, TestContext.get().getUser(), LOG).importDirectory(_directory, DIRECTORY);
        }

        /** @return the number of rows of each skylineprism query table that the folder sees */
        private static Map<String, Long> counts(Container container)
        {
            SkylinePrismSchema schema = new SkylinePrismSchema(TestContext.get().getUser(), container);
            Map<String, Long> counts = new TreeMap<>();
            for (String table : schema.getTableNames())
            {
                counts.put(table, new TableSelector(Objects.requireNonNull(schema.getTable(table, null))).getRowCount());
            }
            return counts;
        }

        private static void deleteFolders(Container parent, User user)
        {
            for (Container child : parent.getChildren())
            {
                if (child.getName().startsWith("SkylinePrismImporterTest"))
                {
                    ContainerManager.delete(child, user);
                }
            }
        }
    }
}
