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

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assert;
import org.junit.Test;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the JSON and CSV files of a Skyline-PRISM output directory. Values are stored as Skyline-PRISM wrote them.
 * Nothing is computed from them.
 */
public class PrismOutputParser
{
    /** Separates the replicate name from the source document in a Skyline-PRISM sample id. */
    public static final String SAMPLE_ID_SEPARATOR = "__@__";
    public static final String DESIGN_TREND = "trend";

    private static final String NOT_AVAILABLE = "NA";
    private static final Set<String> SAMPLE_FIXED_COLUMNS = Set.of("sample_id", "sample", "sample_type", "batch", "acquired_time", "run_order");

    /** Contents of parameters.json. processingDateText is processing_date as written, and processingDate is its parsed value. */
    public record RunInfo(@Nullable String prismVersion, @Nullable String processingDateText, @Nullable Timestamp processingDate, @Nullable String host,
                          @NotNull List<String> sourceFiles, @Nullable Integer sampleCount, @Nullable Integer peptideCount,
                          @Nullable Integer proteinCount, @Nullable Integer proteinGroupCount, @NotNull String json) {}

    /** One row of sample_metadata.csv. The annotations are the columns after the fixed ones, in file order. */
    public record SampleInfo(@NotNull String prismSampleId, @NotNull String replicateName, @Nullable String sourceDocument,
                             @Nullable String sampleType, @Nullable String batch, @Nullable Timestamp acquiredTime,
                             @Nullable Integer runOrder, @NotNull Map<String, String> annotations) {}

    /** One row of protein_groups.csv. */
    public record ProteinGroupInfo(@NotNull String prismGroupId, @Nullable String leadingProtein, @Nullable String leadingAccession,
                                   @Nullable String leadingGene, @Nullable String leadingName, @Nullable String leadingDescription,
                                   @Nullable String memberProteins, @Nullable String subsumedProteins, @Nullable Integer peptideCount,
                                   @Nullable Integer uniquePeptideCount, @Nullable Integer razorPeptideCount,
                                   @Nullable Integer allMappedPeptideCount) {}

    /** Contents of quant/quant_parameters.json. */
    public record ContrastInfo(@NotNull String name, @Nullable String featureLevel, @Nullable String design, @Nullable String testMethod,
                               @Nullable String prior, @Nullable String correction, @Nullable String hitRule,
                               boolean enrichmentEnabled, @NotNull String json)
    {
        public boolean isTrend()
        {
            return DESIGN_TREND.equalsIgnoreCase(design);
        }
    }

    /** One row of quant/differential.csv. */
    public record DifferentialInfo(@NotNull String featureId, @Nullable String label, @Nullable String gene, @Nullable String protein,
                                   @Nullable String accession, @Nullable Double log2Fc, @Nullable Double fc, @Nullable Double aveExpr,
                                   @Nullable Double statistic, @Nullable Double pValue, @Nullable Double adjPValue,
                                   @Nullable Double meanA, @Nullable Double meanB) {}

    /** Contents of quant/differential.csv. */
    public record DifferentialFile(@NotNull List<String> headerLines, @NotNull List<DifferentialInfo> rows) {}

    /** One row of quant/enrichment_terms.csv. */
    public record EnrichmentInfo(@Nullable String direction, @Nullable String source, @Nullable String termId, @Nullable String termName,
                                 @Nullable Double pValue, @Nullable Double foldEnrichment, @Nullable Integer intersectionSize,
                                 @Nullable String genes) {}

    private PrismOutputParser()
    {
    }

    public static @NotNull RunInfo parseParameters(@NotNull String json)
    {
        JSONObject root = new JSONObject(json);
        List<String> sourceFiles = new ArrayList<>();
        JSONArray files = root.optJSONArray("source_files");
        if (files != null)
        {
            for (int i = 0; i < files.length(); i++)
            {
                sourceFiles.add(files.getString(i));
            }
        }
        JSONObject statistics = root.optJSONObject("statistics");
        String processingDate = string(root, "processing_date");
        return new RunInfo(
                string(root, "pipeline_version"),
                processingDate,
                parseInstant(processingDate),
                string(root, "host"),
                sourceFiles,
                integer(statistics, "n_samples"),
                integer(statistics, "n_peptides"),
                integer(statistics, "n_proteins"),
                integer(statistics, "n_protein_groups"),
                json);
    }

    /** @return publish_id from panorama.json, or null if the file does not have one */
    public static @Nullable String parsePublishId(@NotNull String json)
    {
        return string(new JSONObject(json), "publish_id");
    }

    /** @return the file name of a path from parameters.json without its directories and its extension */
    public static @NotNull String getDocumentName(@NotNull String sourceFile)
    {
        // The path was written on the computer that ran Skyline-PRISM, so the separator can be either one.
        String name = sourceFile.substring(Math.max(sourceFile.lastIndexOf('/'), sourceFile.lastIndexOf('\\')) + 1);
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** @throws IllegalArgumentException if a sample_id is in the file more than once */
    public static @NotNull List<SampleInfo> parseSamples(@NotNull Reader reader) throws IOException
    {
        List<SampleInfo> samples = new ArrayList<>();
        Set<String> sampleIds = new HashSet<>();
        try (PrismCsvReader csv = new PrismCsvReader(reader))
        {
            requireColumn(csv, "sample_id", "sample_metadata.csv");
            List<String> annotationColumns = csv.getColumns().stream().filter(c -> !SAMPLE_FIXED_COLUMNS.contains(c)).toList();
            PrismCsvReader.Row row;
            while ((row = csv.nextRow()) != null)
            {
                String sampleId = row.get("sample_id");
                if (sampleId == null)
                {
                    continue;
                }
                requireUnique(sampleIds, sampleId, "sample_id", "sample_metadata.csv");
                int separator = sampleId.lastIndexOf(SAMPLE_ID_SEPARATOR);
                String replicateName = row.get("sample");
                if (replicateName == null)
                {
                    replicateName = separator < 0 ? sampleId : sampleId.substring(0, separator);
                }
                String sourceDocument = separator < 0 ? null : sampleId.substring(separator + SAMPLE_ID_SEPARATOR.length());
                Map<String, String> annotations = new LinkedHashMap<>();
                for (String column : annotationColumns)
                {
                    String value = row.get(column);
                    if (value != null)
                    {
                        annotations.put(column, value);
                    }
                }
                samples.add(new SampleInfo(sampleId, replicateName, sourceDocument, row.get("sample_type"), row.get("batch"),
                        parseLocalDateTime(row.get("acquired_time")), parseInteger(row.get("run_order")), annotations));
            }
        }
        return samples;
    }

    /** @throws IllegalArgumentException if a GroupID is in the file more than once */
    public static @NotNull List<ProteinGroupInfo> parseProteinGroups(@NotNull Reader reader) throws IOException
    {
        List<ProteinGroupInfo> groups = new ArrayList<>();
        Set<String> groupIds = new HashSet<>();
        try (PrismCsvReader csv = new PrismCsvReader(reader))
        {
            requireColumn(csv, "GroupID", "protein_groups.csv");
            PrismCsvReader.Row row;
            while ((row = csv.nextRow()) != null)
            {
                String groupId = row.get("GroupID");
                if (groupId == null)
                {
                    continue;
                }
                requireUnique(groupIds, groupId, "GroupID", "protein_groups.csv");
                groups.add(new ProteinGroupInfo(groupId, text(row.get("LeadingProtein")), text(row.get("LeadingUniProtID")),
                        text(row.get("LeadingGeneName")), text(row.get("LeadingName")), text(row.get("LeadingDescription")),
                        row.get("MemberProteins"), row.get("SubsumedProteins"), parseInteger(row.get("NPeptides")),
                        parseInteger(row.get("NUniquePeptides")), parseInteger(row.get("NRazorPeptides")),
                        parseInteger(row.get("NAllMappedPeptides"))));
            }
        }
        return groups;
    }

    /** @throws IllegalArgumentException if the file does not say what was compared */
    public static @NotNull ContrastInfo parseQuantParameters(@NotNull String json)
    {
        JSONObject root = new JSONObject(json);
        String name = describeContrast(root.optJSONObject("contrast"));
        if (name == null)
        {
            throw new IllegalArgumentException("quant_parameters.json has no contrast with a trend_over or a group_by value");
        }
        // prior_used is the prior that ran. It differs from prior when the requested one could not be fitted.
        String prior = string(root, "prior_used");
        return new ContrastInfo(name, string(root, "level"), string(root, "design"), string(root, "test"),
                prior != null ? prior : string(root, "prior"), string(root, "correction"), string(root, "hit_rule"),
                root.optBoolean("enrichment_enabled", false), json);
    }

    /**
     * Builds the name Skyline-PRISM gives a contrast, as QuantContrast.Describe() does in its source. The name is
     * the same one that panorama.json lists under quant_pages.
     */
    static @Nullable String describeContrast(@Nullable JSONObject contrast)
    {
        if (contrast == null)
        {
            return null;
        }
        String trendOver = string(contrast, "trend_over");
        if (trendOver != null)
        {
            List<String> restrictions = new ArrayList<>();
            JSONArray restrictTo = contrast.optJSONArray("restrict_to");
            for (int i = 0; restrictTo != null && i < restrictTo.length(); i++)
            {
                JSONObject restriction = restrictTo.optJSONObject(i);
                List<String> values = restriction == null ? List.of() : strings(restriction.optJSONArray("values"));
                if (!values.isEmpty())
                {
                    restrictions.add(restriction.optString("column", "") + " = " + String.join(", ", values));
                }
            }
            return "trend over " + trendOver + (restrictions.isEmpty() ? "" : " (restricted to " + String.join("; ", restrictions) + ")");
        }
        String groupBy = string(contrast, "group_by");
        if (groupBy == null)
        {
            return null;
        }
        return String.join(" + ", strings(contrast.optJSONArray("group_b"))) + " vs "
                + String.join(" + ", strings(contrast.optJSONArray("group_a"))) + " by " + groupBy;
    }

    public static @NotNull DifferentialFile parseDifferential(@NotNull Reader reader) throws IOException
    {
        List<DifferentialInfo> rows = new ArrayList<>();
        try (PrismCsvReader csv = new PrismCsvReader(reader))
        {
            requireColumn(csv, "feature_id", "differential.csv");
            PrismCsvReader.Row row;
            while ((row = csv.nextRow()) != null)
            {
                String featureId = row.get("feature_id");
                if (featureId == null)
                {
                    continue;
                }
                rows.add(new DifferentialInfo(featureId, text(row.get("label")), text(row.get("gene")), text(row.get("protein")),
                        text(row.get("accession")), parseDouble(row.get("log2fc")), parseDouble(row.get("fc")),
                        parseDouble(row.get("ave_expr")), parseDouble(row.get("statistic")), parseDouble(row.get("p_value")),
                        parseDouble(row.get("adj_p_value")), parseDouble(row.get("mean_a")), parseDouble(row.get("mean_b"))));
            }
            return new DifferentialFile(List.copyOf(csv.getHeaderLines()), rows);
        }
    }

    public static @NotNull List<EnrichmentInfo> parseEnrichmentTerms(@NotNull Reader reader) throws IOException
    {
        List<EnrichmentInfo> terms = new ArrayList<>();
        try (PrismCsvReader csv = new PrismCsvReader(reader))
        {
            requireColumn(csv, "term_id", "enrichment_terms.csv");
            PrismCsvReader.Row row;
            while ((row = csv.nextRow()) != null)
            {
                // A file written before Skyline-PRISM added the direction column has no such column, and get() returns null.
                terms.add(new EnrichmentInfo(row.get("direction"), row.get("source"), row.get("term_id"), row.get("term_name"),
                        parseDouble(row.get("p_value")), parseDouble(row.get("fold_enrichment")),
                        parseInteger(row.get("intersection_size")), row.get("genes")));
            }
        }
        return terms;
    }

    /**
     * quant_parameters.json has the thresholds of the hit rule only as text and in the saved command line.
     * @param json the contents of quant_parameters.json
     * @param option an option of prism differential that takes a number, for example --alpha
     * @return the number given for the option in "command", or null if the command does not have one
     */
    public static @Nullable Double parseCommandOption(@Nullable String json, String option)
    {
        String command = json == null ? null : new JSONObject(json).optString("command", null);
        if (command == null)
        {
            return null;
        }
        Matcher matcher = Pattern.compile("(?:^|\\s)" + Pattern.quote(option) + "(?:\\s+|=)(\\S+)").matcher(command);
        Double number = matcher.find() ? parseDouble(matcher.group(1)) : null;
        return number == null || number.isInfinite() ? null : number;
    }

    /**
     * @param json the contents of quant_parameters.json
     * @param flag an option of prism differential that takes no value, for example --raw-p
     * @return true if "command" has the flag
     */
    public static boolean hasCommandFlag(@Nullable String json, String flag)
    {
        String command = json == null ? null : new JSONObject(json).optString("command", null);
        return command != null && Pattern.compile("(?:^|\\s)" + Pattern.quote(flag) + "(?:\\s|$)").matcher(command).find();
    }

    /** @return the number, or null for an empty value, NA or NaN */
    public static @Nullable Double parseDouble(@Nullable String value)
    {
        if (value == null || NOT_AVAILABLE.equalsIgnoreCase(value))
        {
            return null;
        }
        try
        {
            double number = Double.parseDouble(value);
            return Double.isNaN(number) ? null : number;
        }
        catch (NumberFormatException e)
        {
            return null;
        }
    }

    private static @Nullable Integer parseInteger(@Nullable String value)
    {
        if (value == null)
        {
            return null;
        }
        try
        {
            return Integer.valueOf(value);
        }
        catch (NumberFormatException e)
        {
            return null;
        }
    }

    /** Skyline-PRISM writes NA for a gene, a label or a description that it does not know. */
    private static @Nullable String text(@Nullable String value)
    {
        return NOT_AVAILABLE.equals(value) ? null : value;
    }

    /** Parses an ISO 8601 date and time. A value with no offset, as .NET writes an unspecified DateTime, is read as local time. */
    private static @Nullable Timestamp parseInstant(@Nullable String value)
    {
        if (value == null)
        {
            return null;
        }
        try
        {
            return Timestamp.from(OffsetDateTime.parse(value).toInstant());
        }
        catch (DateTimeParseException e)
        {
            return parseLocalDateTime(value);
        }
    }

    /** Parses the "2020-01-02 10:57:35" form of acquired_time. */
    private static @Nullable Timestamp parseLocalDateTime(@Nullable String value)
    {
        try
        {
            return value == null ? null : Timestamp.valueOf(LocalDateTime.parse(value.trim().replace(' ', 'T')));
        }
        catch (DateTimeParseException e)
        {
            return null;
        }
    }

    private static void requireUnique(Set<String> seen, String id, String column, String fileName)
    {
        if (!seen.add(id))
        {
            throw new IllegalArgumentException(fileName + " has the " + column + " '" + id + "' more than once");
        }
    }

    private static void requireColumn(PrismCsvReader csv, String column, String fileName)
    {
        if (!csv.hasColumn(column))
        {
            throw new IllegalArgumentException(fileName + " has no " + column + " column");
        }
    }

    private static @Nullable String string(@Nullable JSONObject json, String key)
    {
        return json == null || json.isNull(key) ? null : json.optString(key, null);
    }

    private static @Nullable Integer integer(@Nullable JSONObject json, String key)
    {
        return json == null || json.isNull(key) ? null : Integer.valueOf(json.getInt(key));
    }

    private static @NotNull List<String> strings(@Nullable JSONArray array)
    {
        List<String> values = new ArrayList<>();
        for (int i = 0; array != null && i < array.length(); i++)
        {
            values.add(array.optString(i, ""));
        }
        return values;
    }

    public static class TestCase extends Assert
    {
        @Test
        public void testParseParameters()
        {
            String json = """
                    {
                      "pipeline_version": "26.33.0",
                      "processing_date": "2026-11-29T00:16:51.8136529Z",
                      "host": "HOST1",
                      "source_files": ["C:\\\\data\\\\out\\\\Batch1.parquet", "/data/out/Batch2.parquet"],
                      "fasta_files": null,
                      "statistics": {"n_samples": 192, "n_peptides": 327, "n_proteins": 51, "n_protein_groups": 50}
                    }""";
            RunInfo run = parseParameters(json);
            assertEquals("26.33.0", run.prismVersion());
            assertEquals("HOST1", run.host());
            assertEquals("2026-11-29T00:16:51.8136529Z", run.processingDateText());
            assertEquals(Timestamp.from(Instant.parse("2026-11-29T00:16:51.8136529Z")), run.processingDate());
            assertEquals(List.of("C:\\data\\out\\Batch1.parquet", "/data/out/Batch2.parquet"), run.sourceFiles());
            assertEquals(Integer.valueOf(192), run.sampleCount());
            assertEquals(Integer.valueOf(327), run.peptideCount());
            assertEquals(Integer.valueOf(51), run.proteinCount());
            assertEquals(Integer.valueOf(50), run.proteinGroupCount());
            assertEquals("The whole file should be kept", json, run.json());

            assertEquals("A date with an offset other than Z should be parsed",
                    Timestamp.from(Instant.parse("2026-11-29T00:16:51Z")),
                    parseParameters("{\"processing_date\": \"2026-11-28T16:16:51-08:00\"}").processingDate());
            assertEquals("A date with no offset should be read as local time", Timestamp.valueOf("2026-11-29 00:16:51.8136529"),
                    parseParameters("{\"processing_date\": \"2026-11-29T00:16:51.8136529\"}").processingDate());

            run = parseParameters("{}");
            assertNull(run.prismVersion());
            assertNull(run.processingDateText());
            assertNull(run.processingDate());
            assertNull(run.sampleCount());
            assertTrue(run.sourceFiles().isEmpty());
        }

        @Test
        public void testGetDocumentName()
        {
            assertEquals("Batch1", getDocumentName("C:\\data\\out\\Batch1.parquet"));
            assertEquals("Batch2", getDocumentName("/data/out/Batch2.parquet"));
            assertEquals("Plate.1", getDocumentName("Plate.1.csv"));
            assertEquals("NoExtension", getDocumentName("NoExtension"));
        }

        @Test
        public void testParsePublishId()
        {
            assertEquals("e92f8bd3", parsePublishId("{\"server\": \"https://example.org\", \"publish_id\": \"e92f8bd3\"}"));
            assertNull(parsePublishId("{\"server\": \"https://example.org\"}"));
        }

        @Test
        public void testParseSamples() throws IOException
        {
            String csv = """
                    sample_id,sample,sample_type,batch,acquired_time,run_order,SampleType,AnalyteConcentration,Condition,Week
                    S001__@__Batch1,S001,experimental,Batch1,2020-01-02 10:57:35,64,Unknown,,Control,0
                    Pool__@__1__@__Batch2,,reference,Batch2,,,Standard,1.5,,
                    """;
            List<SampleInfo> samples = parseSamples(new StringReader(csv));
            assertEquals(2, samples.size());

            SampleInfo sample = samples.get(0);
            assertEquals("S001__@__Batch1", sample.prismSampleId());
            assertEquals("S001", sample.replicateName());
            assertEquals("Batch1", sample.sourceDocument());
            assertEquals("experimental", sample.sampleType());
            assertEquals("Batch1", sample.batch());
            assertEquals(Timestamp.valueOf("2020-01-02 10:57:35"), sample.acquiredTime());
            assertEquals(Integer.valueOf(64), sample.runOrder());
            assertEquals("An annotation with no value should be left out, and SampleType should not be taken for sample_type",
                    Map.of("SampleType", "Unknown", "Condition", "Control", "Week", "0"), sample.annotations());
            assertEquals("Annotations should keep the order of the file", List.of("SampleType", "Condition", "Week"),
                    List.copyOf(sample.annotations().keySet()));

            sample = samples.get(1);
            assertEquals("With no sample column the name should be the part before the last separator", "Pool__@__1", sample.replicateName());
            assertEquals("Batch2", sample.sourceDocument());
            assertNull(sample.acquiredTime());
            assertNull(sample.runOrder());
            assertEquals(Map.of("SampleType", "Standard", "AnalyteConcentration", "1.5"), sample.annotations());

            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> parseSamples(new StringReader("sample_id,sample\nS001__@__Batch1,S001\nS001__@__Batch1,S001\n")));
            assertEquals("sample_metadata.csv has the sample_id 'S001__@__Batch1' more than once", e.getMessage());
        }

        @Test
        public void testParseProteinGroups() throws IOException
        {
            String csv = """
                    GroupID,LeadingProtein,LeadingUniProtID,LeadingGeneName,LeadingName,LeadingDescription,MemberProteins,SubsumedProteins,NPeptides,NUniquePeptides,NRazorPeptides,NAllMappedPeptides,UniquePeptides,RazorPeptides,AllPeptides
                    PG0001,A0A075B6H7,A0A075B6H7,IGKV3-7,KV37_HUMAN,NA,A0A075B6H7,A0A0C4DH90 / A0A0C4DH55,3,2,1,3,AAA;CCC,DDD,AAA;CCC;DDD
                    PG0002,P1,P1,NA,P1_HUMAN,"Protein one, isoform 2",P1;P2,,6,5,1,6,,,
                    """;
            List<ProteinGroupInfo> groups = parseProteinGroups(new StringReader(csv));
            assertEquals(2, groups.size());

            ProteinGroupInfo group = groups.get(0);
            assertEquals("PG0001", group.prismGroupId());
            assertEquals("A0A075B6H7", group.leadingAccession());
            assertEquals("IGKV3-7", group.leadingGene());
            assertEquals("KV37_HUMAN", group.leadingName());
            assertNull("NA should be stored as empty", group.leadingDescription());
            assertEquals("A0A0C4DH90 / A0A0C4DH55", group.subsumedProteins());
            assertEquals(Integer.valueOf(3), group.peptideCount());
            assertEquals(Integer.valueOf(2), group.uniquePeptideCount());
            assertEquals(Integer.valueOf(1), group.razorPeptideCount());
            assertEquals(Integer.valueOf(3), group.allMappedPeptideCount());

            group = groups.get(1);
            assertNull("NA should be stored as empty", group.leadingGene());
            assertEquals("Protein one, isoform 2", group.leadingDescription());
            assertEquals("P1;P2", group.memberProteins());
            assertNull(group.subsumedProteins());

            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> parseProteinGroups(new StringReader("GroupID,NPeptides\nPG0001,3\nPG0001,4\n")));
            assertEquals("protein_groups.csv has the GroupID 'PG0001' more than once", e.getMessage());
        }

        @Test
        public void testParseQuantParameters()
        {
            String json = """
                    {
                      "level": "protein",
                      "contrast": {"group_by": "Condition", "group_a": ["Control"], "group_b": ["Treated", "Mild"]},
                      "design": "unpaired",
                      "test": "moderated",
                      "prior": "limma-trend-intensity-n-peptides",
                      "prior_used": "limma-trend",
                      "correction": "bh",
                      "hit_rule": "adj.P < 0.05, |log2FC| >= 1",
                      "enrichment_enabled": true
                    }""";
            ContrastInfo contrast = parseQuantParameters(json);
            assertEquals("Arm B should come first, as in the name Skyline-PRISM writes", "Treated + Mild vs Control by Condition", contrast.name());
            assertEquals("protein", contrast.featureLevel());
            assertEquals("unpaired", contrast.design());
            assertEquals("moderated", contrast.testMethod());
            assertEquals("The prior should be the one that ran", "limma-trend", contrast.prior());
            assertEquals("bh", contrast.correction());
            assertEquals("adj.P < 0.05, |log2FC| >= 1", contrast.hitRule());
            assertTrue(contrast.enrichmentEnabled());
            assertFalse(contrast.isTrend());
            assertEquals(json, contrast.json());

            contrast = parseQuantParameters("{\"contrast\": {\"trend_over\": \"Week\"}, \"design\": \"trend\", \"prior\": \"limma-trend\"}");
            assertEquals("trend over Week", contrast.name());
            assertTrue(contrast.isTrend());
            assertEquals("limma-trend", contrast.prior());
            assertFalse(contrast.enrichmentEnabled());

            contrast = parseQuantParameters("""
                    {"contrast": {"trend_over": "Visit (Week)", "restrict_to": [
                      {"column": "Study", "values": ["Verapamil"]}, {"column": "Arm", "values": ["Drug", "Placebo"]}, {"column": "Site", "values": []}]},
                     "design": "trend"}""");
            assertEquals("trend over Visit (Week) (restricted to Study = Verapamil; Arm = Drug, Placebo)", contrast.name());

            try
            {
                parseQuantParameters("{\"design\": \"unpaired\"}");
                fail("A file with no contrast should not be parsed");
            }
            catch (IllegalArgumentException e)
            {
                assertTrue(e.getMessage().contains("has no contrast"));
            }
        }

        @Test
        public void testParseCommandOption()
        {
            String json = """
                    {"command": "prism differential -d \\"C:\\\\data\\\\out\\" --design unpaired --alpha 0.05 --min-log2fc=1 --report --alphabet 3"}""";
            assertEquals("The number after --alpha should be returned", Double.valueOf(0.05), parseCommandOption(json, "--alpha"));
            assertEquals("A number joined to the option with = should be returned", Double.valueOf(1), parseCommandOption(json, "--min-log2fc"));
            assertNull("An option that takes no number should have no value", parseCommandOption(json, "--report"));
            assertNull("An option that takes text should have no value", parseCommandOption(json, "--design"));
            assertNull("An option that is not in the command should have no value", parseCommandOption(json, "--detection-q"));
            assertNull("A file with no command should have no value", parseCommandOption("{\"design\": \"trend\"}", "--alpha"));
            assertNull("A missing file should have no value", parseCommandOption(null, "--alpha"));

            assertTrue("A flag in the command should be found", hasCommandFlag(json, "--report"));
            assertFalse("A flag that only starts another option should not be found", hasCommandFlag(json, "--rep"));
            assertFalse("A flag that is not in the command should not be found", hasCommandFlag(json, "--raw-p"));
            assertTrue("A flag at the end of the command should be found", hasCommandFlag("{\"command\": \"prism differential --raw-p\"}", "--raw-p"));
            assertFalse("A missing file should have no flag", hasCommandFlag(null, "--raw-p"));
        }

        @Test
        public void testParseDifferential() throws IOException
        {
            String csv = """
                    # trend: Week from 0 to 8 (span 8); log2fc is the modeled change ACROSS that span, slope = log2fc / span
                    # n: 160 samples; tested 2 of 2
                    feature_id,label,gene,protein,accession,log2fc,fc,ave_expr,statistic,p_value,adj_p_value,mean_a,mean_b
                    PG0006,IGLV5-48,IGLV5-48,LV548_HUMAN,A0A075B6I7,-0.40822446151991509,0.75355020464787137,11.3,-1.6,2.3771240441934974E-16,0.99,11.5,11.1
                    PG0042,NA,NA,P00001_TEST,P00001,4.5,NaN,16.3,9.0,NA,,14.1,18.6
                    """;
            DifferentialFile file = parseDifferential(new StringReader(csv));
            assertEquals(2, file.headerLines().size());
            assertEquals("# n: 160 samples; tested 2 of 2", file.headerLines().get(1));
            assertEquals(2, file.rows().size());

            DifferentialInfo row = file.rows().get(0);
            assertEquals("PG0006", row.featureId());
            assertEquals("IGLV5-48", row.gene());
            assertEquals("A0A075B6I7", row.accession());
            assertEquals(Double.valueOf(-0.40822446151991509), row.log2Fc());
            assertEquals(Double.valueOf(2.3771240441934974E-16), row.pValue());

            row = file.rows().get(1);
            assertNull("NA should be stored as empty", row.label());
            assertNull("NA should be stored as empty", row.gene());
            assertEquals("P00001_TEST", row.protein());
            assertNull("NaN should be stored as empty", row.fc());
            assertNull("NA should be stored as empty", row.pValue());
            assertNull(row.adjPValue());
            assertEquals(Double.valueOf(18.6), row.meanB());
        }

        @Test
        public void testParseEnrichmentTerms() throws IOException
        {
            String withoutDirection = """
                    source,term_id,term_name,p_value,fold_enrichment,intersection_size,genes
                    GO:CC,GO:0031012,extracellular matrix,4.677424491569636E-13,2.5661916854778033,65,COL14A1;HMCN2
                    """;
            List<EnrichmentInfo> terms = parseEnrichmentTerms(new StringReader(withoutDirection));
            assertEquals(1, terms.size());
            EnrichmentInfo term = terms.getFirst();
            assertNull("A file with no direction column should give an empty direction", term.direction());
            assertEquals("GO:CC", term.source());
            assertEquals("GO:0031012", term.termId());
            assertEquals("extracellular matrix", term.termName());
            assertEquals(Double.valueOf(4.677424491569636E-13), term.pValue());
            assertEquals(Integer.valueOf(65), term.intersectionSize());
            assertEquals("COL14A1;HMCN2", term.genes());

            String withDirection = """
                    direction,source,term_id,term_name,p_value,fold_enrichment,intersection_size,genes
                    up,REAC,REAC:R-HSA-1474244,"Extracellular matrix, organization",3.5E-10,2.38,63,CDH1
                    """;
            term = parseEnrichmentTerms(new StringReader(withDirection)).getFirst();
            assertEquals("up", term.direction());
            assertEquals("Extracellular matrix, organization", term.termName());
        }
    }
}
