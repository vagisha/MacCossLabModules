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

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the JSON files of a Skyline-PRISM output directory, and the dates and numbers in its sample metadata. Values
 * are stored as Skyline-PRISM wrote them. Nothing is computed from them.
 */
public class PrismOutputParser
{
    private static final String NOT_AVAILABLE = "NA";

    /** Contents of parameters.json. processingDateText is processing_date as written, and processingDate is its parsed value. */
    public record RunInfo(@Nullable String prismVersion, @Nullable String processingDateText, @Nullable Timestamp processingDate, @Nullable String host,
                          @NotNull List<String> sourceFiles, @Nullable Integer sampleCount, @Nullable Integer peptideCount,
                          @Nullable Integer proteinCount, @Nullable Integer proteinGroupCount, @NotNull String json) {}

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

    static @Nullable Integer parseInteger(@Nullable String value)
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
    static @Nullable Timestamp parseLocalDateTime(@Nullable String value)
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

    private static @Nullable String string(@Nullable JSONObject json, String key)
    {
        return json == null || json.isNull(key) ? null : json.optString(key, null);
    }

    private static @Nullable Integer integer(@Nullable JSONObject json, String key)
    {
        return json == null || json.isNull(key) ? null : Integer.valueOf(json.getInt(key));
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
    }
}
