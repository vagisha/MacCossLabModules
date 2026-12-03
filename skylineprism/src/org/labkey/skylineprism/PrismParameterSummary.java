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
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The tables at the top of a Skyline-PRISM report, read from the files that the report is made from. The labels and
 * the order follow the report. Every value is one that Skyline-PRISM wrote.
 */
public final class PrismParameterSummary
{
    private static final String NONE = "(none)";
    // The header lines of differential.csv, for example
    // "# method: moderated t (limma-trend prior), unpaired, Benjamini-Hochberg" and "# n: 80 vs 80; tested 51 of 51".
    private static final Pattern METHOD_LINE = Pattern.compile("(?m)^# method: (.+)$");
    private static final Pattern COUNT_LINE = Pattern.compile("(?m)^# n: ([^;\\r\\n]+); tested (.+)$");

    private PrismParameterSummary()
    {
    }

    /** The run that produced the results, from parameters.json. sourceFiles and isolationSchemes can be empty. */
    public record AnalysisInformation(@Nullable String pipeline, @Nullable String processingDate, @Nullable String computer,
                                      @NotNull List<String> sourceFiles, @NotNull List<String> isolationSchemes) {}

    /** One contrast, from the header lines of differential.csv. A part that the lines do not give is null. */
    public record QuantInformation(@Nullable String method, @Nullable String multipleTesting, @Nullable String groups,
                                   @Nullable String featuresTested) {}

    public static @NotNull AnalysisInformation analysisInformation(@Nullable String parametersJson)
    {
        if (parametersJson == null)
        {
            return new AnalysisInformation(null, null, null, List.of(), List.of());
        }
        JSONObject json = new JSONObject(parametersJson);
        String version = json.optString("pipeline_version", null);
        List<String> sourceFiles = new ArrayList<>();
        JSONArray files = json.optJSONArray("source_files");
        for (int i = 0; files != null && i < files.length(); i++)
        {
            sourceFiles.add(files.optString(i, ""));
        }
        // One scheme is written as an object and several as a list.
        List<String> schemes = new ArrayList<>();
        Object isolation = json.opt("isolation_schemes");
        if (isolation instanceof JSONObject scheme)
        {
            addSummary(schemes, scheme);
        }
        else if (isolation instanceof JSONArray array)
        {
            for (int i = 0; i < array.length(); i++)
            {
                addSummary(schemes, array.optJSONObject(i));
            }
        }
        return new AnalysisInformation(version == null ? null : "PRISM v" + version, json.optString("processing_date", null),
                json.optString("host", null), sourceFiles, schemes);
    }

    private static void addSummary(List<String> schemes, @Nullable JSONObject scheme)
    {
        String summary = scheme == null ? null : scheme.optString("summary", null);
        if (summary != null)
        {
            schemes.add(summary);
        }
    }

    /**
     * The settings of each processing stage, as "key=value" parts in the order of the report's Processing Parameters
     * table. A stage has the method that ran and the settings that the method reads. The report also lists a setting
     * of other kinds when its value is not Skyline-PRISM's default. Those are not listed here, because parameters.json
     * does not say what the defaults are. Every setting is in the file itself.
     * @return the stage label and its settings, for the stages that are in the file
     */
    public static @NotNull Map<String, String> processingParameters(@Nullable String parametersJson)
    {
        Map<String, String> rows = new LinkedHashMap<>();
        JSONObject parameters = parametersJson == null ? null : new JSONObject(parametersJson).optJSONObject("processing_parameters");
        if (parameters == null)
        {
            return rows;
        }

        JSONObject rollup = parameters.optJSONObject("transition_rollup");
        if (rollup != null)
        {
            List<String> parts = parts(rollup, "method", "min_transitions", "use_ms1");
            switch (rollup.optString("method", "").toLowerCase())
            {
                case "topn" -> parts.addAll(parts(rollup, "topn_count", "topn_selection", "topn_weighting"));
                case "consensus" -> parts.addAll(parts(rollup, "consensus_regularization"));
                case "library_assist" ->
                {
                    if (!rollup.isNull("library_path"))
                    {
                        parts.addAll(parts(rollup, "library_path"));
                    }
                    parts.addAll(parts(rollup, "library_min_fragments", "library_mz_tolerance", "library_outlier_threshold",
                            "library_remove_outliers", "library_fitting_method"));
                    if ("noise_gated_ratio".equalsIgnoreCase(rollup.optString("library_fitting_method", null)))
                    {
                        parts.addAll(parts(rollup, "library_noise_sigma"));
                    }
                }
                default -> {}
            }
            put(rows, "Transition -> peptide rollup", parts);
        }

        JSONObject normalization = parameters.optJSONObject("global_normalization");
        if (normalization != null)
        {
            put(rows, "Peptide normalization", parts(normalization, "method"));
        }

        JSONObject outliers = parameters.optJSONObject("sample_outlier_detection");
        if (outliers != null)
        {
            List<String> parts = parts(outliers, "enabled");
            if (outliers.optBoolean("enabled", false))
            {
                parts.addAll(parts(outliers, "action", "method"));
            }
            put(rows, "Sample outlier detection", parts);
        }

        JSONObject batch = parameters.optJSONObject("batch_correction");
        if (batch != null)
        {
            List<String> parts = parts(batch, "enabled");
            if (batch.optBoolean("enabled", false))
            {
                parts.addAll(parts(batch, "peptide_level", "protein_level", "method"));
                if (batch.optBoolean("reference_anchored", false))
                {
                    parts.addAll(parts(batch, "reference_anchored", "reference_type"));
                }
            }
            put(rows, "Batch correction", parts);
        }

        JSONObject parsimony = parameters.optJSONObject("parsimony");
        if (parsimony != null)
        {
            List<String> parts = parts(parsimony, "enabled");
            if (parsimony.optBoolean("enabled", true))
            {
                parts.addAll(parts(parsimony, "shared_peptide_handling"));
                if (!parsimony.isNull("fasta_path"))
                {
                    parts.addAll(parts(parsimony, "fasta_path", "enzyme", "enzyme_specificity"));
                }
            }
            put(rows, "Protein parsimony", parts);
        }

        JSONObject proteinRollup = parameters.optJSONObject("protein_rollup");
        if (proteinRollup != null)
        {
            List<String> parts = parts(proteinRollup, "method", "min_peptides");
            JSONObject topn = proteinRollup.optJSONObject("topn");
            if (topn != null && "topn".equalsIgnoreCase(proteinRollup.optString("method", null)))
            {
                parts(topn, "n", "selection").forEach(part -> parts.add("topn." + part));
            }
            put(rows, "Peptide -> protein rollup", parts);
        }

        JSONObject proteinNormalization = parameters.optJSONObject("protein_normalization");
        if (proteinNormalization != null)
        {
            put(rows, "Protein normalization", parts(proteinNormalization, "method"));
        }

        JSONObject qcReport = parameters.optJSONObject("qc_report");
        if (qcReport != null)
        {
            put(rows, "QC report", parts(qcReport, "enabled", "save_plots", "peak_quality"));
        }
        return rows;
    }

    private static void put(Map<String, String> rows, String label, List<String> parts)
    {
        if (!parts.isEmpty())
        {
            rows.put(label, String.join(", ", parts));
        }
    }

    /** @return "key=value" for each of the keys that the section has, in the order given */
    private static List<String> parts(JSONObject section, String... keys)
    {
        List<String> parts = new ArrayList<>();
        for (String key : keys)
        {
            if (section.has(key))
            {
                parts.add(key + "=" + format(section.opt(key)));
            }
        }
        return parts;
    }

    /** A value as the report writes it. True and False for a flag, and (none) for a setting with no value. */
    private static String format(@Nullable Object value)
    {
        if (value == null || JSONObject.NULL.equals(value))
        {
            return NONE;
        }
        if (value instanceof Boolean flag)
        {
            return flag ? "True" : "False";
        }
        return String.valueOf(value);
    }

    /**
     * The "# method:" line gives the test, the design and the multiple-testing correction, with the correction last.
     * The "# n:" line gives the group sizes and the number of features tested.
     */
    public static @NotNull QuantInformation quantInformation(@Nullable String headerLines)
    {
        String method = null;
        String multipleTesting = null;
        String groups = null;
        String featuresTested = null;
        if (headerLines != null)
        {
            Matcher methodLine = METHOD_LINE.matcher(headerLines);
            if (methodLine.find())
            {
                String text = methodLine.group(1).trim();
                int lastComma = text.lastIndexOf(", ");
                method = lastComma < 0 ? text : text.substring(0, lastComma);
                multipleTesting = lastComma < 0 ? null : text.substring(lastComma + 2);
            }
            Matcher countLine = COUNT_LINE.matcher(headerLines);
            if (countLine.find())
            {
                groups = countLine.group(1).trim();
                featuresTested = countLine.group(2).trim();
            }
        }
        return new QuantInformation(method, multipleTesting, groups, featuresTested);
    }

    public static class TestCase extends Assert
    {
        @Test
        public void testAnalysisInformation()
        {
            AnalysisInformation info = analysisInformation("""
                    {"pipeline_version": "26.33.0", "processing_date": "2026-11-28T10:00:00Z", "host": "test-host",
                     "source_files": ["C:\\\\data\\\\out\\\\Batch1.parquet", "/data/out/Batch2.parquet"],
                     "isolation_schemes": {"name": "A", "summary": "50 windows, 400-900 m/z, 10 Th"}}""");
            assertEquals("PRISM v26.33.0", info.pipeline());
            assertEquals("The date should be the text in the file", "2026-11-28T10:00:00Z", info.processingDate());
            assertEquals("test-host", info.computer());
            assertEquals(List.of("C:\\data\\out\\Batch1.parquet", "/data/out/Batch2.parquet"), info.sourceFiles());
            assertEquals("One scheme is written as an object", List.of("50 windows, 400-900 m/z, 10 Th"), info.isolationSchemes());

            info = analysisInformation("{\"isolation_schemes\": [{\"summary\": \"A\"}, {\"name\": \"no summary\"}, {\"summary\": \"B\"}]}");
            assertEquals("Several schemes are written as a list", List.of("A", "B"), info.isolationSchemes());
            assertNull("A file with no version should have no pipeline", info.pipeline());
            assertTrue(info.sourceFiles().isEmpty());
            assertTrue("A missing file should have no source files", analysisInformation(null).sourceFiles().isEmpty());
        }

        @Test
        public void testProcessingParameters()
        {
            Map<String, String> rows = processingParameters("""
                    {"processing_parameters": {
                      "transition_rollup": {"method": "sum", "min_transitions": 3, "topn_count": 3, "use_ms1": false, "library_path": null},
                      "global_normalization": {"method": "rt_lowess", "rt_lowess": {"frac": 0.3}},
                      "batch_correction": {"enabled": false, "method": "combat", "peptide_level": false},
                      "protein_rollup": {"method": "median_polish", "min_peptides": 3, "topn": {"n": 3, "selection": "median_abundance"}},
                      "protein_normalization": {"method": "median"},
                      "parsimony": {"fasta_path": null, "shared_peptide_handling": "all_groups"},
                      "qc_report": {"enabled": true, "save_plots": false, "peak_quality": true},
                      "sample_outlier_detection": {"enabled": true, "action": "report", "method": "iqr", "iqr_multiplier": 1.5}}}""");
            assertEquals("The stages should be in the order of the report", List.of("Transition -> peptide rollup", "Peptide normalization",
                    "Sample outlier detection", "Batch correction", "Protein parsimony", "Peptide -> protein rollup", "Protein normalization",
                    "QC report"), List.copyOf(rows.keySet()));
            assertEquals("A setting of another rollup method should be left out", "method=sum, min_transitions=3, use_ms1=False",
                    rows.get("Transition -> peptide rollup"));
            assertEquals("method=rt_lowess", rows.get("Peptide normalization"));
            assertEquals("enabled=True, action=report, method=iqr", rows.get("Sample outlier detection"));
            assertEquals("A stage that is off should have only the flag", "enabled=False", rows.get("Batch correction"));
            assertEquals("shared_peptide_handling=all_groups", rows.get("Protein parsimony"));
            assertEquals("method=median_polish, min_peptides=3", rows.get("Peptide -> protein rollup"));
            assertEquals("enabled=True, save_plots=False, peak_quality=True", rows.get("QC report"));

            rows = processingParameters("""
                    {"processing_parameters": {
                      "transition_rollup": {"method": "topn", "min_transitions": 1, "use_ms1": true, "topn_count": 3, "topn_selection": "correlation", "topn_weighting": "sqrt"},
                      "batch_correction": {"enabled": true, "method": "combat", "peptide_level": true, "protein_level": true, "reference_anchored": true, "reference_type": "reference"},
                      "protein_rollup": {"method": "topn", "min_peptides": 2, "topn": {"n": 3, "selection": "median_abundance"}}}}""");
            assertEquals("method=topn, min_transitions=1, use_ms1=True, topn_count=3, topn_selection=correlation, topn_weighting=sqrt",
                    rows.get("Transition -> peptide rollup"));
            assertEquals("enabled=True, peptide_level=True, protein_level=True, method=combat, reference_anchored=True, reference_type=reference",
                    rows.get("Batch correction"));
            assertEquals("method=topn, min_peptides=2, topn.n=3, topn.selection=median_abundance", rows.get("Peptide -> protein rollup"));
            assertFalse("A stage that is not in the file should have no row", rows.containsKey("QC report"));

            assertTrue("A file with no processing parameters should have no rows", processingParameters("{}").isEmpty());
            assertTrue("A missing file should have no rows", processingParameters(null).isEmpty());
        }

        @Test
        public void testQuantInformation()
        {
            QuantInformation info = quantInformation("""
                    # contrast: Condition = Treated vs Control (positive log2FC is higher in Treated)
                    # method: moderated t (limma-trend-intensity-n-peptides prior), unpaired, Benjamini-Hochberg
                    # n: 80 vs 80; tested 51 of 51
                    # hit rule (rows are NOT filtered by it): adj.P < 0.05, |log2FC| >= 1""");
            assertEquals("The method should be the line without the correction", "moderated t (limma-trend-intensity-n-peptides prior), unpaired",
                    info.method());
            assertEquals("The correction should be the last part of the line", "Benjamini-Hochberg", info.multipleTesting());
            assertEquals("80 vs 80", info.groups());
            assertEquals("51 of 51", info.featuresTested());

            info = quantInformation("# method: Welch t");
            assertEquals("Welch t", info.method());
            assertNull("A method line with one part should have no correction", info.multipleTesting());
            assertNull("A missing n line should give no groups", info.groups());
            assertNull(quantInformation(null).method());
        }
    }
}
