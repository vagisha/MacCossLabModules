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

import org.jetbrains.annotations.Nullable;
import org.junit.Assert;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a CSV file written by Skyline-PRISM, one row at a time. The lines that start with # before the column header
 * are returned by getHeaderLines(). Column names are case-sensitive, because a replicate annotation can have the
 * name of a fixed column in a different case.
 */
public class PrismCsvReader implements Closeable
{
    private static final char COMMENT = '#';
    private static final char BYTE_ORDER_MARK = '\uFEFF';

    private final BufferedReader _reader;
    private final List<String> _headerLines = new ArrayList<>();
    private final List<String> _columns;
    private final Map<String, Integer> _columnIndex = new HashMap<>();

    /** One row of the file. */
    public static class Row
    {
        private final Map<String, Integer> _columnIndex;
        private final List<String> _values;

        private Row(Map<String, Integer> columnIndex, List<String> values)
        {
            _columnIndex = columnIndex;
            _values = values;
        }

        /** @return the value in the named column, or null if the file has no such column or the value is empty */
        public @Nullable String get(String column)
        {
            Integer index = _columnIndex.get(column);
            return index == null ? null : get(index);
        }

        /** @return the value at the column index, or null if the row is shorter than that or the value is empty */
        public @Nullable String get(int index)
        {
            if (index >= _values.size())
            {
                return null;
            }
            String value = _values.get(index);
            return value.isEmpty() ? null : value;
        }
    }

    public PrismCsvReader(Reader reader) throws IOException
    {
        _reader = reader instanceof BufferedReader buffered ? buffered : new BufferedReader(reader);
        readHeaderLines();
        List<String> columns = readRecord();
        _columns = columns == null ? List.of() : List.copyOf(columns);
        for (int i = 0; i < _columns.size(); i++)
        {
            _columnIndex.putIfAbsent(_columns.get(i), i);
        }
    }

    public List<String> getHeaderLines()
    {
        return _headerLines;
    }

    public List<String> getColumns()
    {
        return _columns;
    }

    public boolean hasColumn(String column)
    {
        return _columnIndex.containsKey(column);
    }

    /** @return the next row that is not a blank line, or null at the end of the file */
    public @Nullable Row nextRow() throws IOException
    {
        List<String> record;
        while ((record = readRecord()) != null)
        {
            if (record.size() > 1 || !record.getFirst().isEmpty())
            {
                return new Row(_columnIndex, record);
            }
        }
        return null;
    }

    @Override
    public void close() throws IOException
    {
        _reader.close();
    }

    private void readHeaderLines() throws IOException
    {
        _reader.mark(1);
        int c = _reader.read();
        if (c != BYTE_ORDER_MARK)
        {
            _reader.reset();
        }
        while (true)
        {
            _reader.mark(1);
            c = _reader.read();
            _reader.reset();
            if (c != COMMENT)
            {
                return;
            }
            _headerLines.add(_reader.readLine());
        }
    }

    /** @return the fields of the next record, or null at the end of the file. A quoted field can contain a line break. */
    private @Nullable List<String> readRecord() throws IOException
    {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean readAny = false;
        int c;
        while ((c = _reader.read()) != -1)
        {
            readAny = true;
            if (quoted)
            {
                if (c != '"')
                {
                    field.append((char) c);
                    continue;
                }
                // Two double quotes inside a quoted field are one double quote. A single one ends the quoted part.
                _reader.mark(1);
                if (_reader.read() == '"')
                {
                    field.append('"');
                }
                else
                {
                    _reader.reset();
                    quoted = false;
                }
            }
            else if (c == '"' && field.isEmpty())
            {
                quoted = true;
            }
            else if (c == ',')
            {
                fields.add(field.toString());
                field.setLength(0);
            }
            else if (c == '\n')
            {
                break;
            }
            else if (c != '\r')
            {
                field.append((char) c);
            }
        }
        if (!readAny)
        {
            return null;
        }
        fields.add(field.toString());
        return fields;
    }

    public static class TestCase extends Assert
    {
        @Test
        public void testHeaderLinesAndColumns() throws IOException
        {
            String csv = "# contrast: Condition = Treated vs Control\n# hit rule: adj.P < 0.05, |log2FC| >= 1\nfeature_id,label\nPG0001,A\n";
            try (PrismCsvReader reader = new PrismCsvReader(new StringReader(csv)))
            {
                assertEquals("Lines that start with # should be returned whole, commas included",
                        List.of("# contrast: Condition = Treated vs Control", "# hit rule: adj.P < 0.05, |log2FC| >= 1"), reader.getHeaderLines());
                assertEquals(List.of("feature_id", "label"), reader.getColumns());
                Row row = reader.nextRow();
                assertNotNull(row);
                assertEquals("PG0001", row.get("feature_id"));
                assertEquals("A", row.get("label"));
                assertNull("Expected one data row", reader.nextRow());
            }
        }

        @Test
        public void testQuotedValues() throws IOException
        {
            String csv = "a,b,c\r\n\"one, two\",\"say \"\"hi\"\"\",\"line 1\nline 2\"\r\n";
            try (PrismCsvReader reader = new PrismCsvReader(new StringReader(csv)))
            {
                assertTrue(reader.getHeaderLines().isEmpty());
                Row row = reader.nextRow();
                assertNotNull(row);
                assertEquals("A quoted value should keep its comma", "one, two", row.get("a"));
                assertEquals("Two double quotes should be read as one", "say \"hi\"", row.get("b"));
                assertEquals("A quoted value should keep its line break", "line 1\nline 2", row.get("c"));
                assertNull(reader.nextRow());
            }
        }

        @Test
        public void testEmptyValuesAndShortRows() throws IOException
        {
            String csv = "\uFEFFa,b,c\n1,,3\n\n4\n";
            try (PrismCsvReader reader = new PrismCsvReader(new StringReader(csv)))
            {
                assertEquals("The byte order mark should not be part of the first column name", List.of("a", "b", "c"), reader.getColumns());
                Row row = reader.nextRow();
                assertNotNull(row);
                assertNull("An empty value should be null", row.get("b"));
                assertEquals("3", row.get("c"));
                assertNull("A column that is not in the file should be null", row.get("d"));
                row = reader.nextRow();
                assertNotNull("The blank line should be skipped", row);
                assertEquals("4", row.get("a"));
                assertNull("A value past the end of a short row should be null", row.get("c"));
                assertNull(reader.nextRow());
            }
        }

        @Test
        public void testColumnNamesAreCaseSensitive() throws IOException
        {
            String csv = "sample_type,SampleType,Sample_Type\nqc,Unknown,x\n";
            try (PrismCsvReader reader = new PrismCsvReader(new StringReader(csv)))
            {
                Row row = reader.nextRow();
                assertNotNull(row);
                assertEquals("qc", row.get("sample_type"));
                assertEquals("Unknown", row.get("SampleType"));
                assertEquals("x", row.get("Sample_Type"));
            }
        }

        @Test
        public void testEmptyFile() throws IOException
        {
            try (PrismCsvReader reader = new PrismCsvReader(new StringReader("")))
            {
                assertTrue(reader.getColumns().isEmpty());
                assertNull(reader.nextRow());
            }
        }
    }
}
