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

import dev.hardwood.InputFile;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import dev.hardwood.schema.ColumnSchema;
import org.jetbrains.annotations.Nullable;
import org.junit.Assert;
import org.junit.Test;
import org.labkey.api.module.ModuleLoader;
import org.labkey.api.util.JunitUtil;
import org.labkey.skylineprism.SkylinePrismModule;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a Parquet file written by Skyline-PRISM, one row at a time. The file must have a flat schema, with no nested
 * or repeated columns. Column names are case-sensitive. This is the only class that uses the Parquet library.
 */
public class PrismParquetReader implements Closeable
{
    private final ParquetFileReader _fileReader;
    private final RowReader _rowReader;
    private final List<String> _columns;
    private final List<String> _doubleColumns;
    private final Map<String, Integer> _columnIndex = new HashMap<>();

    public PrismParquetReader(Path file) throws IOException
    {
        _fileReader = ParquetFileReader.open(InputFile.of(file));
        try
        {
            if (!_fileReader.getFileSchema().isFlatSchema())
            {
                throw new IOException(file.getFileName() + " has nested columns");
            }
            List<String> columns = new ArrayList<>();
            List<String> doubleColumns = new ArrayList<>();
            for (ColumnSchema column : _fileReader.getFileSchema().getColumns())
            {
                _columnIndex.putIfAbsent(column.name(), columns.size());
                columns.add(column.name());
                if (column.type() == PhysicalType.DOUBLE)
                {
                    doubleColumns.add(column.name());
                }
            }
            _columns = List.copyOf(columns);
            _doubleColumns = List.copyOf(doubleColumns);
            _rowReader = _fileReader.rowReader();
        }
        catch (IOException | RuntimeException e)
        {
            _fileReader.close();
            throw e;
        }
    }

    public List<String> getColumns()
    {
        return _columns;
    }

    /** @return the columns that hold double values, in file order */
    public List<String> getDoubleColumns()
    {
        return _doubleColumns;
    }

    public boolean hasColumn(String column)
    {
        return _columnIndex.containsKey(column);
    }

    /** Moves to the next row. @return false at the end of the file */
    public boolean nextRow()
    {
        if (!_rowReader.hasNext())
        {
            return false;
        }
        _rowReader.next();
        return true;
    }

    /** @return the value of the current row in the named column, or null if the file has no such column or the value is null */
    public @Nullable String getString(String column)
    {
        Integer index = _columnIndex.get(column);
        return index == null || _rowReader.isNull(index) ? null : _rowReader.getString(index);
    }

    /** @return the value of the current row in the named column, or null if the file has no such column or the value is null */
    public @Nullable Double getDouble(String column)
    {
        Integer index = _columnIndex.get(column);
        return index == null || _rowReader.isNull(index) ? null : _rowReader.getDouble(index);
    }

    @Override
    public void close() throws IOException
    {
        _rowReader.close();
        _fileReader.close();
    }

    /** Reads the corrected_proteins.parquet that Skyline-PRISM 26.33.0 wrote for the cohort sample data. */
    public static class TestCase extends Assert
    {
        private static final String SAMPLE_DATA = "SkylinePrism/Cohort-Output/corrected_proteins.parquet";

        @Test
        public void testCorrectedProteins() throws IOException
        {
            Path file = JunitUtil.getSampleData(ModuleLoader.getInstance().getModule(SkylinePrismModule.class), SAMPLE_DATA).toPath();
            try (PrismParquetReader reader = new PrismParquetReader(file))
            {
                assertEquals("The first column should be the protein group id", "protein_group", reader.getColumns().getFirst());
                assertEquals("Each of the 192 samples should have a column of double values", 192, reader.getDoubleColumns().size());
                assertTrue("A sample column should be named with the sample_id of sample_metadata.csv",
                        reader.getDoubleColumns().contains("S001__@__Batch1"));
                assertFalse("A column that is not in the file should not be found", reader.hasColumn("Protein_Group"));

                int rows = 0;
                Double value = null;
                while (reader.nextRow())
                {
                    rows++;
                    assertNull("A column that is not in the file should have no value", reader.getString("no_such_column"));
                    if ("PG0006".equals(reader.getString("protein_group")))
                    {
                        value = reader.getDouble("S001__@__Batch1");
                    }
                }
                assertEquals("The file should have a row for each of the 51 protein groups", 51, rows);
                assertNotNull("PG0006 should have a value for S001__@__Batch1", value);
                assertEquals("The value of PG0006 for S001__@__Batch1 should be the one in the file", 3655.6947, value, 0.0001);
            }
        }
    }
}
