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

package org.labkey.skylineprism;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.Assert;
import org.junit.Test;
import org.labkey.api.data.Container;
import org.labkey.api.data.DbSchema;
import org.labkey.api.data.DbSchemaType;
import org.labkey.api.data.SQLFragment;
import org.labkey.api.data.SimpleFilter;
import org.labkey.api.data.Sort;
import org.labkey.api.data.SqlSelector;
import org.labkey.api.data.Table;
import org.labkey.api.data.TableInfo;
import org.labkey.api.data.TableSelector;
import org.labkey.api.query.FieldKey;
import org.labkey.skylineprism.model.PrismContrast;
import org.labkey.skylineprism.model.PrismResult;
import org.labkey.skylineprism.model.PrismRun;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class SkylinePrismManager
{
    /** Separates the accessions of the proteins in a group that cannot be told apart. */
    public static final String ACCESSION_SEPARATOR = " / ";

    private static final String COL_ID = "Id";
    private static final String TARGETEDMS_SCHEMA = "targetedms";
    private static final String TARGETEDMS_RUNS = "Runs";
    private static final String TARGETEDMS_REPLICATE = "Replicate";
    private static final String TARGETEDMS_PEPTIDE_GROUP = "PeptideGroup";
    private static final String TARGETEDMS_PROTEIN = "Protein";
    // The extension of a Skyline document's file name.
    private static final String DOCUMENT_EXTENSION_PATTERN = "\\.sky(\\.zip)?$";
    // The end of the file name of a document uploaded from Skyline, which adds the date and time of the upload to the
    // name, as in Study_2026-01-31_14-05-59.sky.zip.
    private static final String UPLOADED_DOCUMENT_PATTERN = "_[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}\\.sky\\.zip$";

    private SkylinePrismManager()
    {
    }

    public static @NotNull DbSchema getSchema()
    {
        return DbSchema.get(SkylinePrismSchema.SCHEMA_NAME, DbSchemaType.Module);
    }

    public static TableInfo getTableInfoAnalysisRun()
    {
        return getSchema().getTable(SkylinePrismSchema.TABLE_ANALYSIS_RUN);
    }

    public static TableInfo getTableInfoAnalysisInput()
    {
        return getSchema().getTable(SkylinePrismSchema.TABLE_ANALYSIS_INPUT);
    }

    public static TableInfo getTableInfoSample()
    {
        return getSchema().getTable(SkylinePrismSchema.TABLE_SAMPLE);
    }

    public static TableInfo getTableInfoSampleAnnotation()
    {
        return getSchema().getTable(SkylinePrismSchema.TABLE_SAMPLE_ANNOTATION);
    }

    public static TableInfo getTableInfoProteinGroup()
    {
        return getSchema().getTable(SkylinePrismSchema.TABLE_PROTEIN_GROUP);
    }

    public static TableInfo getTableInfoProteinAbundance()
    {
        return getSchema().getTable(SkylinePrismSchema.TABLE_PROTEIN_ABUNDANCE);
    }

    public static TableInfo getTableInfoContrast()
    {
        return getSchema().getTable(SkylinePrismSchema.TABLE_CONTRAST);
    }

    public static TableInfo getTableInfoDifferentialResult()
    {
        return getSchema().getTable(SkylinePrismSchema.TABLE_DIFFERENTIAL_RESULT);
    }

    public static TableInfo getTableInfoSampleValue()
    {
        return getSchema().getTable(SkylinePrismSchema.TABLE_SAMPLE_VALUE);
    }

    public static TableInfo getTableInfoEnrichmentTerm()
    {
        return getSchema().getTable(SkylinePrismSchema.TABLE_ENRICHMENT_TERM);
    }

    /** Deletes the folder's analysis runs. The rows of every other table go with them, through ON DELETE CASCADE. */
    public static void deleteContainer(@NotNull Container c)
    {
        Table.delete(getTableInfoAnalysisRun(), SimpleFilter.createContainerFilter(c));
    }

    /** Deletes one analysis run of the folder and, through ON DELETE CASCADE, the rows of every other table that belong to it. */
    public static void deleteRun(@NotNull Container c, int runId)
    {
        SimpleFilter filter = SimpleFilter.createContainerFilter(c);
        filter.addCondition(FieldKey.fromParts(COL_ID), runId);
        Table.delete(getTableInfoAnalysisRun(), filter);
    }

    public static @Nullable PrismRun getRun(@NotNull Container c, int runId)
    {
        SimpleFilter filter = SimpleFilter.createContainerFilter(c);
        filter.addCondition(FieldKey.fromParts(COL_ID), runId);
        return new TableSelector(getTableInfoAnalysisRun(), filter, null).getObject(PrismRun.class);
    }

    public static @NotNull List<PrismRun> getRuns(@NotNull Container c)
    {
        return new TableSelector(getTableInfoAnalysisRun(), SimpleFilter.createContainerFilter(c), new Sort("-ProcessingDate"))
                .getArrayList(PrismRun.class);
    }

    /** @return the contrast, or null if it is not in a run of the folder */
    public static @Nullable PrismContrast getContrast(@NotNull Container c, int contrastId)
    {
        SQLFragment sql = new SQLFragment("SELECT C.* FROM ").append(getTableInfoContrast(), "C")
                .append(" INNER JOIN ").append(getTableInfoAnalysisRun(), "R").append(" ON R.Id = C.AnalysisRunId")
                .append(" WHERE C.Id = ? AND R.Container = ?").add(contrastId).add(c.getId());
        return new SqlSelector(getSchema(), sql).getObject(PrismContrast.class);
    }

    public static @NotNull List<PrismContrast> getContrasts(int runId)
    {
        return new TableSelector(getTableInfoContrast(), new SimpleFilter(FieldKey.fromParts("AnalysisRunId"), runId), new Sort("Id"))
                .getArrayList(PrismContrast.class);
    }

    /** @return the result, or null if it is not in a contrast of a run of the folder */
    public static @Nullable PrismResult getResult(@NotNull Container c, int resultId)
    {
        SQLFragment sql = new SQLFragment("SELECT D.* FROM ").append(getTableInfoDifferentialResult(), "D")
                .append(" INNER JOIN ").append(getTableInfoContrast(), "C").append(" ON C.Id = D.ContrastId")
                .append(" INNER JOIN ").append(getTableInfoAnalysisRun(), "R").append(" ON R.Id = C.AnalysisRunId")
                .append(" WHERE D.Id = ? AND R.Container = ?").add(resultId).add(c.getId());
        return new SqlSelector(getSchema(), sql).getObject(PrismResult.class);
    }

    /** A per-sample value of a result, with the sample's value of the contrast's group_by annotation. */
    public record SamplePoint(String replicateName, String groupValue, Double value) {}

    /** @param groupBy the annotation that splits the samples into the contrast's arms, or null */
    public static @NotNull List<SamplePoint> getSamplePoints(int resultId, @Nullable String groupBy)
    {
        SQLFragment sql = new SQLFragment("SELECT S.ReplicateName, A.Value AS GroupValue, V.Value FROM ")
                .append(getTableInfoSampleValue(), "V")
                .append(" INNER JOIN ").append(getTableInfoSample(), "S").append(" ON S.Id = V.SampleId")
                .append(" LEFT JOIN ").append(getTableInfoSampleAnnotation(), "A").append(" ON A.SampleId = S.Id AND A.Name = ?").add(groupBy)
                .append(" WHERE V.DifferentialResultId = ?").add(resultId)
                .append(" ORDER BY S.RunOrder, S.ReplicateName");
        return new SqlSelector(getSchema(), sql).getArrayList(SamplePoint.class);
    }

    /** The abundance of a protein group in one sample, with the sample's type and its value of an annotation. */
    public record AbundancePoint(int sampleId, String replicateName, String sampleType, String groupValue, Double value) {}

    /**
     * The abundances of one protein group of a run, from corrected_proteins.parquet, with each sample's value of an annotation.
     * @param prismGroupId the group's id in Skyline-PRISM, which is the feature id of a protein-level result
     * @param annotation the annotation whose value is returned as the group value
     * @param restrictTo annotations and the values that a sample must have one of. A sample that does not is left out
     */
    public static @NotNull List<AbundancePoint> getAbundancePoints(int runId, @NotNull String prismGroupId, @NotNull String annotation,
                                                                @NotNull Map<String, List<String>> restrictTo)
    {
        SQLFragment sql = new SQLFragment("SELECT S.Id AS SampleId, S.ReplicateName, S.SampleType, A.Value AS GroupValue, PA.Value FROM ")
                .append(getTableInfoProteinAbundance(), "PA")
                .append(" INNER JOIN ").append(getTableInfoProteinGroup(), "G").append(" ON G.Id = PA.ProteinGroupId")
                .append(" INNER JOIN ").append(getTableInfoSample(), "S").append(" ON S.Id = PA.SampleId")
                .append(" LEFT JOIN ").append(getTableInfoSampleAnnotation(), "A").append(" ON A.SampleId = S.Id AND A.Name = ?").add(annotation)
                .append(" WHERE G.AnalysisRunId = ? AND G.PrismGroupId = ?").add(runId).add(prismGroupId);
        restrictTo.forEach((column, values) -> {
            if (!values.isEmpty())
            {
                sql.append(" AND EXISTS (SELECT 1 FROM ").append(getTableInfoSampleAnnotation(), "R")
                        .append(" WHERE R.SampleId = S.Id AND R.Name = ? AND R.Value ").add(column);
                getSchema().getSqlDialect().appendInClauseSql(sql, values);
                sql.append(")");
            }
        });
        sql.append(" ORDER BY S.RunOrder, S.ReplicateName");
        return new SqlSelector(getSchema(), sql).getArrayList(AbundancePoint.class);
    }

    /** @return for each sample of the run that has annotations, its annotation values by annotation name */
    public static @NotNull Map<Integer, Map<String, String>> getSampleAnnotations(int runId)
    {
        SQLFragment sql = new SQLFragment("SELECT A.SampleId, A.Name, A.Value FROM ").append(getTableInfoSampleAnnotation(), "A")
                .append(" INNER JOIN ").append(getTableInfoSample(), "S").append(" ON S.Id = A.SampleId")
                .append(" WHERE S.AnalysisRunId = ? ORDER BY A.Name").add(runId);
        Map<Integer, Map<String, String>> annotations = new HashMap<>();
        new SqlSelector(getSchema(), sql).forEach(rs ->
                annotations.computeIfAbsent(rs.getInt(1), id -> new LinkedHashMap<>()).put(rs.getString(2), rs.getString(3)));
        return annotations;
    }

    /** A targetedms peptide group whose protein accession matches a feature. */
    public record SkylineProtein(long peptideGroupId, String label, String fileName) {}

    /**
     * @return the peptide groups in the folder's Skyline documents that have a protein with one of the accessions,
     * the documents the run was computed from first
     */
    public static @NotNull List<SkylineProtein> getSkylineProteins(@NotNull Container c, int runId, @NotNull List<String> accessions)
    {
        if (accessions.isEmpty())
        {
            return List.of();
        }
        SQLFragment sql = new SQLFragment("SELECT DISTINCT G.Id AS PeptideGroupId, G.Label, TR.FileName, ")
                .append(documentMatch(new SQLFragment("TR.FileName"), new SQLFragment("?").add(runId))).append(" AS FromRun")
                .append(" FROM ").append(targetedMSTable(TARGETEDMS_PROTEIN), "P")
                .append(" INNER JOIN ").append(targetedMSTable(TARGETEDMS_PEPTIDE_GROUP), "G").append(" ON G.Id = P.PeptideGroupId")
                .append(" INNER JOIN ").append(targetedMSTable(TARGETEDMS_RUNS), "TR").append(" ON TR.Id = G.RunId")
                .append(" WHERE TR.Container = ? AND TR.Deleted = ? AND P.Accession ").add(c.getId()).add(false);
        getSchema().getSqlDialect().appendInClauseSql(sql, accessions);
        sql.append(" ORDER BY FromRun DESC, TR.FileName, G.Id");
        return new SqlSelector(getSchema(), sql).getArrayList(SkylineProtein.class);
    }

    /**
     * SQL for a column of the targetedms peptide group that has a protein whose accession is one of the accessions in a
     * DifferentialResult row's Accession, which joins them with " / ". The group is in the run's folder. A group in a
     * document the run was computed from comes first, and of several such groups the newest.
     * @param resultAlias the alias of the DifferentialResult table
     * @param column the column of targetedms.PeptideGroup to select, aliased G
     */
    public static @NotNull SQLFragment skylineProteinSql(@NotNull String resultAlias, @NotNull String column)
    {
        return new SQLFragment("(SELECT G.").append(column).append(" FROM ")
                .append(targetedMSTable(TARGETEDMS_PROTEIN), "P")
                .append(" INNER JOIN ").append(targetedMSTable(TARGETEDMS_PEPTIDE_GROUP), "G").append(" ON G.Id = P.PeptideGroupId")
                .append(" INNER JOIN ").append(targetedMSTable(TARGETEDMS_RUNS), "TR").append(" ON TR.Id = G.RunId")
                .append(" INNER JOIN ").append(getTableInfoContrast(), "PC").append(" ON PC.Id = " + resultAlias + ".ContrastId")
                .append(" INNER JOIN ").append(getTableInfoAnalysisRun(), "PR").append(" ON PR.Id = PC.AnalysisRunId")
                .append(" WHERE TR.Container = PR.Container AND TR.Deleted = ?").add(false)
                .append(" AND P.Accession = ANY(string_to_array(" + resultAlias + ".Accession, ?))").add(ACCESSION_SEPARATOR)
                .append(" ORDER BY ").append(documentMatch(new SQLFragment("TR.FileName"), new SQLFragment("PR.Id")))
                .append(" DESC, G.Id DESC LIMIT 1)");
    }

    /**
     * SQL for a column of the targetedms run of a Sample row. The run is the Skyline document named by SourceDocument, in
     * the run's folder, that has a replicate named ReplicateName. The newest such run is selected.
     * @param sampleAlias the alias of the Sample table
     * @param column the column of targetedms.Runs to select, aliased TR
     */
    public static @NotNull SQLFragment skylineDocumentSql(@NotNull String sampleAlias, @NotNull String column)
    {
        return new SQLFragment("(SELECT TR.").append(column).append(" FROM ")
                .append(targetedMSTable(TARGETEDMS_RUNS), "TR")
                .append(" INNER JOIN ").append(targetedMSTable(TARGETEDMS_REPLICATE), "TP").append(" ON TP.RunId = TR.Id")
                .append(" INNER JOIN ").append(getTableInfoAnalysisRun(), "PR").append(" ON PR.Id = " + sampleAlias + ".AnalysisRunId")
                .append(" WHERE TR.Container = PR.Container AND TR.Deleted = ?").add(false)
                .append(" AND TP.Name = " + sampleAlias + ".ReplicateName")
                .append(" AND ").append(isDocumentSql(new SQLFragment("TR.FileName"), new SQLFragment(sampleAlias + ".SourceDocument")))
                .append(" ORDER BY TR.Id DESC LIMIT 1)");
    }

    /** SQL that is true when a targetedms document file name matches an AnalysisInput.DocumentName of the run. */
    private static SQLFragment documentMatch(SQLFragment fileName, SQLFragment runId)
    {
        return new SQLFragment("EXISTS (SELECT 1 FROM ").append(getTableInfoAnalysisInput(), "AI")
                .append(" WHERE AI.AnalysisRunId = ").append(runId)
                .append(" AND ").append(isDocumentSql(fileName, new SQLFragment("AI.DocumentName"))).append(")");
    }

    /**
     * SQL that is true when fileName is the file name of the Skyline document named documentName. The file name is the
     * document's name and .sky or .sky.zip. A document uploaded from Skyline also has the date and time of the upload
     * between the two, and matches with or without them.
     */
    static SQLFragment isDocumentSql(SQLFragment fileName, SQLFragment documentName)
    {
        return new SQLFragment("(").append(documentName).append(" IN (regexp_replace(").append(fileName).append(", ?, ''), regexp_replace(")
                .add(DOCUMENT_EXTENSION_PATTERN).append(fileName).append(", ?, '')))").add(UPLOADED_DOCUMENT_PATTERN);
    }

    private static TableInfo targetedMSTable(String name)
    {
        return DbSchema.get(TARGETEDMS_SCHEMA, DbSchemaType.Module).getTable(name);
    }

    public static class TestCase extends Assert
    {
        private static boolean isDocument(String fileName, String documentName)
        {
            SQLFragment sql = new SQLFragment("SELECT CASE WHEN ")
                    .append(isDocumentSql(new SQLFragment("?").add(fileName), new SQLFragment("?").add(documentName)))
                    .append(" THEN 1 ELSE 0 END");
            return new SqlSelector(getSchema(), sql).getObject(Integer.class) == 1;
        }

        @Test
        public void testIsDocumentSql()
        {
            assertTrue("A shared document should match its name", isDocument("Study.sky.zip", "Study"));
            assertTrue("A document that is not shared should match its name", isDocument("Study.sky", "Study"));
            assertTrue("A document uploaded from Skyline should match without the date and time of the upload",
                    isDocument("Study_2026-01-31_14-05-59.sky.zip", "Study"));
            assertTrue("A document whose own name ends in a date and time should match that name",
                    isDocument("Study_2026-01-31_14-05-59.sky.zip", "Study_2026-01-31_14-05-59"));
            assertTrue("A dot in the name should be kept", isDocument("Plate.1_2026-01-31_14-05-59.sky.zip", "Plate.1"));
            assertFalse("Another document should not match", isDocument("Study2.sky.zip", "Study"));
            assertFalse("A name that only starts with the document's name should not match", isDocument("Study_rerun.sky.zip", "Study"));
            assertFalse("A date without a time is not what Skyline adds", isDocument("Study_2026-01-31.sky.zip", "Study"));
            assertFalse("A file that is not a Skyline document should not match", isDocument("Study.parquet", "Study"));
        }
    }
}
