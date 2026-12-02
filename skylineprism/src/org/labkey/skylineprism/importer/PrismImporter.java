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
import org.labkey.skylineprism.importer.PrismOutputParser.ContrastInfo;
import org.labkey.skylineprism.importer.PrismOutputParser.DifferentialFile;
import org.labkey.skylineprism.importer.PrismOutputParser.DifferentialInfo;
import org.labkey.skylineprism.importer.PrismOutputParser.EnrichmentInfo;
import org.labkey.skylineprism.importer.PrismOutputParser.ProteinGroupInfo;
import org.labkey.skylineprism.importer.PrismOutputParser.RunInfo;
import org.labkey.skylineprism.importer.PrismOutputParser.SampleInfo;

import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Copies the results in a Skyline-PRISM output directory to the skylineprism tables, in one transaction.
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
    private static final String DIFFERENTIAL_CSV = "differential.csv";
    private static final String DIFFERENTIAL_VALUES_CSV = "differential_values.csv";
    private static final String ENRICHMENT_TERMS_CSV = "enrichment_terms.csv";

    private static final String COL_FEATURE_ID = "feature_id";
    private static final String COL_LABEL = "label";
    private static final String COL_PROTEIN_GROUP = "protein_group";
    private static final int SAMPLE_VALUE_BATCH_SIZE = 5000;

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

        Path samplesFile = optionalFile(directory, SAMPLE_METADATA_CSV);
        List<SampleInfo> samples = samplesFile == null ? null : PrismOutputParser.parseSamples(newReader(samplesFile));

        Path groupsFile = optionalFile(directory, PROTEIN_GROUPS_CSV);
        List<ProteinGroupInfo> groups = groupsFile == null ? List.of() : PrismOutputParser.parseProteinGroups(newReader(groupsFile));

        Path abundancesFile = optionalFile(directory, CORRECTED_PROTEINS_PARQUET);

        Path quantDirectory = directory.resolve(QUANT_DIRECTORY);
        Path quantParametersFile = optionalFile(quantDirectory, QUANT_PARAMETERS_JSON);
        Path differentialFile = optionalFile(quantDirectory, DIFFERENTIAL_CSV);
        ContrastInfo contrast = null;
        DifferentialFile differential = null;
        if (quantParametersFile != null && differentialFile != null)
        {
            contrast = PrismOutputParser.parseQuantParameters(Files.readString(quantParametersFile));
            differential = PrismOutputParser.parseDifferential(newReader(differentialFile));
        }
        else
        {
            _log.info("No contrast was imported. A contrast needs both {} and {} in the {} directory.",
                    QUANT_PARAMETERS_JSON, DIFFERENTIAL_CSV, QUANT_DIRECTORY);
        }

        try (DbScope.Transaction transaction = _schema.getScope().ensureTransaction())
        {
            // Two jobs for the same directory would both find no AnalysisRun row and both insert one. The lock is held until the transaction ends.
            new SqlExecutor(_schema).execute("SELECT pg_advisory_xact_lock(hashtext(?))", _container.getId() + "/" + filePath);
            int runId = saveRun(run, directory.getFileName().toString(), filePath, publishId);
            saveInputs(runId, run.sourceFiles());
            Map<String, Integer> sampleIds = saveSamples(runId, samples);
            saveProteinGroups(runId, groups);
            if (abundancesFile != null)
            {
                saveProteinAbundances(runId, abundancesFile, sampleIds);
            }
            if (contrast != null)
            {
                saveContrast(runId, contrast, differential, sampleIds, quantDirectory);
            }
            transaction.commit();
            return runId;
        }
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
     * Makes the run's Sample rows match the file, or leaves them as saved when there is no file. A sample that is
     * already saved keeps its row, so the SampleValue rows of the contrasts imported earlier still reference it.
     * @param samples the rows of sample_metadata.csv, or null if the directory has no such file
     * @return the Id of each Sample row by Skyline-PRISM sample id
     */
    private Map<String, Integer> saveSamples(int runId, @Nullable List<SampleInfo> samples) throws SQLException
    {
        if (samples == null)
        {
            Map<String, Integer> savedIds = selectSampleIds(runId);
            _log.info("Kept the {} saved samples.", savedIds.size());
            return savedIds;
        }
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

    private void saveProteinGroups(int runId, List<ProteinGroupInfo> groups) throws SQLException
    {
        String table = SkylinePrismManager.getTableInfoProteinGroup().getSelectName();
        new SqlExecutor(_schema).execute("DELETE FROM " + table + " WHERE AnalysisRunId = ?", runId);
        List<List<Object>> rows = new ArrayList<>();
        for (ProteinGroupInfo group : groups)
        {
            rows.add(Arrays.asList(runId, group.prismGroupId(), group.leadingProtein(), group.leadingAccession(), group.leadingGene(),
                    group.leadingName(), group.leadingDescription(), group.memberProteins(), group.subsumedProteins(),
                    integer(group.peptideCount()), integer(group.uniquePeptideCount()), integer(group.razorPeptideCount()),
                    integer(group.allMappedPeptideCount())));
        }
        Table.batchExecute(_schema, "INSERT INTO " + table
                + " (AnalysisRunId, PrismGroupId, LeadingProtein, LeadingAccession, LeadingGene, LeadingName, LeadingDescription,"
                + " MemberProteins, SubsumedProteins, PeptideCount, UniquePeptideCount, RazorPeptideCount, AllMappedPeptideCount)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", rows);
        _log.info("Protein groups: {}", rows.size());
    }

    /**
     * Reads corrected_proteins.parquet, which has one row per protein group and one column per sample, into one row
     * per value. saveProteinGroups has already deleted the ProteinAbundance rows of the earlier import, with the
     * ProteinGroup rows that they reference.
     */
    private void saveProteinAbundances(int runId, Path abundancesFile, Map<String, Integer> sampleIds) throws IOException, SQLException
    {
        String sql = "INSERT INTO " + SkylinePrismManager.getTableInfoProteinAbundance().getSelectName()
                + " (ProteinGroupId, SampleId, Value) VALUES (?, ?, ?)";
        Map<String, Integer> groupIds = new SqlSelector(_schema, "SELECT PrismGroupId, Id FROM "
                + SkylinePrismManager.getTableInfoProteinGroup().getSelectName() + " WHERE AnalysisRunId = ?", runId).getValueMap();
        try (PrismParquetReader parquet = new PrismParquetReader(abundancesFile))
        {
            if (!parquet.hasColumn(COL_PROTEIN_GROUP))
            {
                throw new IllegalArgumentException(CORRECTED_PROTEINS_PARQUET + " has no " + COL_PROTEIN_GROUP + " column");
            }
            // The columns of double values are the samples. The Sample row of each one that is a sample of the run.
            Map<String, Integer> columnSampleIds = new LinkedHashMap<>();
            for (String column : parquet.getDoubleColumns())
            {
                Integer sampleId = sampleIds.get(column);
                if (sampleId == null)
                {
                    _log.warn("Skipped column '{}' of {}. It is not a sample in {}.", column, CORRECTED_PROTEINS_PARQUET, SAMPLE_METADATA_CSV);
                }
                else
                {
                    columnSampleIds.put(column, sampleId);
                }
            }

            List<List<Object>> values = new ArrayList<>();
            int valueCount = 0;
            int groupCount = 0;
            int skippedGroups = 0;
            while (parquet.nextRow())
            {
                Integer groupId = groupIds.get(parquet.getString(COL_PROTEIN_GROUP));
                if (groupId == null)
                {
                    skippedGroups++;
                    continue;
                }
                groupCount++;
                for (Map.Entry<String, Integer> column : columnSampleIds.entrySet())
                {
                    Double value = parquet.getDouble(column.getKey());
                    if (value != null && !value.isNaN())
                    {
                        values.add(Arrays.asList(groupId, column.getValue(), value));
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
            _log.info("Protein abundances: {} for {} protein groups and {} samples", valueCount, groupCount, columnSampleIds.size());
            if (skippedGroups > 0)
            {
                _log.warn("Skipped {} rows of {}. Their protein groups are not in {}.", skippedGroups, CORRECTED_PROTEINS_PARQUET, PROTEIN_GROUPS_CSV);
            }
        }
    }

    private void saveContrast(int runId, ContrastInfo contrast, DifferentialFile differential, Map<String, Integer> sampleIds,
                              Path quantDirectory) throws IOException, SQLException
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
        row.put("HeaderLines", String.join("\n", differential.headerLines()));
        row.put("TestedCount", differential.rows().size());
        Table.insert(_user, table, row);
        int contrastId = Objects.requireNonNull(selectContrastId(runId, contrast));

        String resultTable = SkylinePrismManager.getTableInfoDifferentialResult().getSelectName();
        List<List<Object>> results = new ArrayList<>();
        for (DifferentialInfo result : differential.rows())
        {
            results.add(Arrays.asList(contrastId, result.featureId(), result.label(), result.gene(), result.protein(),
                    result.accession(), number(result.log2Fc()), number(result.fc()), number(result.aveExpr()),
                    number(result.statistic()), number(result.pValue()), number(result.adjPValue()), number(result.meanA()),
                    number(result.meanB())));
        }
        Table.batchExecute(_schema, "INSERT INTO " + resultTable
                + " (ContrastId, FeatureId, Label, Gene, Protein, Accession, Log2Fc, Fc, AveExpr, Statistic, PValue, AdjPValue, MeanA, MeanB)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", results);
        _log.info("Differential results: {}", results.size());

        Path valuesFile = quantDirectory.resolve(DIFFERENTIAL_VALUES_CSV);
        if (Files.isRegularFile(valuesFile))
        {
            if (contrast.isTrend())
            {
                // Skyline-PRISM writes no per-sample values for a trend, and does not remove the file of the contrast before it.
                _log.info("Ignored {}. The design is a trend, so the file is from an earlier contrast.", DIFFERENTIAL_VALUES_CSV);
            }
            else
            {
                Map<String, Integer> resultIds = new SqlSelector(_schema, "SELECT FeatureId, Id FROM " + resultTable
                        + " WHERE ContrastId = ?", contrastId).getValueMap();
                saveSampleValues(valuesFile, resultIds, sampleIds);
            }
        }

        Path enrichmentFile = quantDirectory.resolve(ENRICHMENT_TERMS_CSV);
        if (Files.isRegularFile(enrichmentFile))
        {
            if (contrast.enrichmentEnabled())
            {
                saveEnrichmentTerms(contrastId, PrismOutputParser.parseEnrichmentTerms(newReader(enrichmentFile)));
            }
            else
            {
                _log.info("Ignored {}. Enrichment is not enabled in {}, so the file is from an earlier contrast.",
                        ENRICHMENT_TERMS_CSV, QUANT_PARAMETERS_JSON);
            }
        }
    }

    /** A contrast is the same one when its name and its feature level match. The name does not include the level. */
    private @Nullable Integer selectContrastId(int runId, ContrastInfo contrast)
    {
        return new SqlSelector(_schema, "SELECT Id FROM " + SkylinePrismManager.getTableInfoContrast().getSelectName()
                + " WHERE AnalysisRunId = ? AND Name = ? AND FeatureLevel IS NOT DISTINCT FROM ?",
                runId, contrast.name(), contrast.featureLevel()).getObject(Integer.class);
    }

    /** Reads differential_values.csv, which has one row per feature and one column per sample, into one row per value. */
    private void saveSampleValues(Path valuesFile, Map<String, Integer> resultIds, Map<String, Integer> sampleIds)
            throws IOException, SQLException
    {
        String sql = "INSERT INTO " + SkylinePrismManager.getTableInfoSampleValue().getSelectName()
                + " (DifferentialResultId, SampleId, Value) VALUES (?, ?, ?)";
        try (PrismCsvReader csv = new PrismCsvReader(newReader(valuesFile)))
        {
            if (!csv.hasColumn(COL_FEATURE_ID))
            {
                throw new IllegalArgumentException(DIFFERENTIAL_VALUES_CSV + " has no " + COL_FEATURE_ID + " column");
            }
            List<String> columns = csv.getColumns();
            // The Sample row of each column. null for feature_id, label and a column that is not a sample of the run.
            Integer[] columnSampleIds = new Integer[columns.size()];
            int sampleColumns = 0;
            for (int i = 0; i < columns.size(); i++)
            {
                String column = columns.get(i);
                if (COL_FEATURE_ID.equals(column) || COL_LABEL.equals(column))
                {
                    continue;
                }
                columnSampleIds[i] = sampleIds.get(column);
                if (columnSampleIds[i] == null)
                {
                    _log.warn("Skipped column '{}' of {}. It is not a sample in {}.", column, DIFFERENTIAL_VALUES_CSV, SAMPLE_METADATA_CSV);
                }
                else
                {
                    sampleColumns++;
                }
            }

            List<List<Object>> values = new ArrayList<>();
            int valueCount = 0;
            int featureCount = 0;
            int skippedFeatures = 0;
            PrismCsvReader.Row row;
            while ((row = csv.nextRow()) != null)
            {
                Integer resultId = resultIds.get(row.get(COL_FEATURE_ID));
                if (resultId == null)
                {
                    skippedFeatures++;
                    continue;
                }
                featureCount++;
                for (int i = 0; i < columnSampleIds.length; i++)
                {
                    Double value = columnSampleIds[i] == null ? null : PrismOutputParser.parseDouble(row.get(i));
                    if (value != null)
                    {
                        values.add(Arrays.asList(resultId, columnSampleIds[i], value));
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
            if (skippedFeatures > 0)
            {
                _log.warn("Skipped {} rows of {}. Their features are not in {}.", skippedFeatures, DIFFERENTIAL_VALUES_CSV, DIFFERENTIAL_CSV);
            }
        }
    }

    private void saveEnrichmentTerms(int contrastId, List<EnrichmentInfo> terms) throws SQLException
    {
        List<List<Object>> rows = new ArrayList<>();
        for (EnrichmentInfo term : terms)
        {
            rows.add(Arrays.asList(contrastId, term.direction(), term.source(), term.termId(), term.termName(), number(term.pValue()),
                    number(term.foldEnrichment()), integer(term.intersectionSize()), term.genes()));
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

    private static BufferedReader newReader(Path file) throws IOException
    {
        return Files.newBufferedReader(file, StandardCharsets.UTF_8);
    }

    // Table.batchExecute binds a plain null as VARCHAR, which PostgreSQL rejects for a number or timestamp column.
    // These wrap a null value with the column's type.

    private static Object number(@Nullable Double value)
    {
        return value != null ? value : new Parameter.TypedValue(null, JdbcType.DOUBLE);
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
