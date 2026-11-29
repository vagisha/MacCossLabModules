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
import org.labkey.api.data.Container;
import org.labkey.api.data.DbSchema;
import org.labkey.api.data.DbSchemaType;
import org.labkey.api.data.SimpleFilter;
import org.labkey.api.data.Table;
import org.labkey.api.data.TableInfo;

public class SkylinePrismManager
{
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
}
