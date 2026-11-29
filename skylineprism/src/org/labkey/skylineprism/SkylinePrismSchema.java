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
import org.labkey.api.collections.CaseInsensitiveTreeSet;
import org.labkey.api.data.Container;
import org.labkey.api.data.ContainerFilter;
import org.labkey.api.data.TableInfo;
import org.labkey.api.module.Module;
import org.labkey.api.query.DefaultSchema;
import org.labkey.api.query.QuerySchema;
import org.labkey.api.query.UserSchema;
import org.labkey.api.security.User;
import org.labkey.skylineprism.query.SkylinePrismTable;
import org.labkey.skylineprism.query.SkylinePrismTable.ParentJoin;

import java.util.List;
import java.util.Set;

public class SkylinePrismSchema extends UserSchema
{
    public static final String SCHEMA_NAME = "skylineprism";
    private static final String SCHEMA_DESCRIPTION = "Results imported from Skyline-PRISM output directories";

    public static final String TABLE_ANALYSIS_RUN = "AnalysisRun";
    public static final String TABLE_ANALYSIS_INPUT = "AnalysisInput";
    public static final String TABLE_SAMPLE = "Sample";
    public static final String TABLE_SAMPLE_ANNOTATION = "SampleAnnotation";
    public static final String TABLE_PROTEIN_GROUP = "ProteinGroup";
    public static final String TABLE_CONTRAST = "Contrast";
    public static final String TABLE_DIFFERENTIAL_RESULT = "DifferentialResult";
    public static final String TABLE_SAMPLE_VALUE = "SampleValue";
    public static final String TABLE_ENRICHMENT_TERM = "EnrichmentTerm";

    private static final String COL_ANALYSIS_RUN_ID = "AnalysisRunId";
    private static final String COL_SAMPLE_ID = "SampleId";
    private static final String COL_CONTRAST_ID = "ContrastId";
    private static final String COL_DIFFERENTIAL_RESULT_ID = "DifferentialResultId";

    private static final Set<String> TABLE_NAMES = new CaseInsensitiveTreeSet(List.of(
            TABLE_ANALYSIS_RUN, TABLE_ANALYSIS_INPUT, TABLE_SAMPLE, TABLE_SAMPLE_ANNOTATION, TABLE_PROTEIN_GROUP,
            TABLE_CONTRAST, TABLE_DIFFERENTIAL_RESULT, TABLE_SAMPLE_VALUE, TABLE_ENRICHMENT_TERM));

    public SkylinePrismSchema(User user, Container container)
    {
        super(SCHEMA_NAME, SCHEMA_DESCRIPTION, user, container, SkylinePrismManager.getSchema());
    }

    public static void register(Module module)
    {
        DefaultSchema.registerProvider(SCHEMA_NAME, new DefaultSchema.SchemaProvider(module)
        {
            @Override
            public QuerySchema createSchema(DefaultSchema schema, Module module)
            {
                return new SkylinePrismSchema(schema.getUser(), schema.getContainer());
            }
        });
    }

    @Override
    public @Nullable TableInfo createTable(String name, ContainerFilter cf)
    {
        if (TABLE_ANALYSIS_RUN.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoAnalysisRun(), this, cf, List.of());
        }
        if (TABLE_ANALYSIS_INPUT.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoAnalysisInput(), this, cf, List.of(toAnalysisRun()));
        }
        if (TABLE_SAMPLE.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoSample(), this, cf, List.of(toAnalysisRun()));
        }
        if (TABLE_SAMPLE_ANNOTATION.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoSampleAnnotation(), this, cf, List.of(toSample(), toAnalysisRun()));
        }
        if (TABLE_PROTEIN_GROUP.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoProteinGroup(), this, cf, List.of(toAnalysisRun()));
        }
        if (TABLE_CONTRAST.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoContrast(), this, cf, List.of(toAnalysisRun()));
        }
        if (TABLE_DIFFERENTIAL_RESULT.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoDifferentialResult(), this, cf, List.of(toContrast(), toAnalysisRun()));
        }
        if (TABLE_SAMPLE_VALUE.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoSampleValue(), this, cf,
                    List.of(toDifferentialResult(), toContrast(), toAnalysisRun()));
        }
        if (TABLE_ENRICHMENT_TERM.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoEnrichmentTerm(), this, cf, List.of(toContrast(), toAnalysisRun()));
        }
        return null;
    }

    @Override
    public @NotNull Set<String> getTableNames()
    {
        return TABLE_NAMES;
    }

    private static ParentJoin toAnalysisRun()
    {
        return new ParentJoin(COL_ANALYSIS_RUN_ID, SkylinePrismManager.getTableInfoAnalysisRun());
    }

    private static ParentJoin toSample()
    {
        return new ParentJoin(COL_SAMPLE_ID, SkylinePrismManager.getTableInfoSample());
    }

    private static ParentJoin toContrast()
    {
        return new ParentJoin(COL_CONTRAST_ID, SkylinePrismManager.getTableInfoContrast());
    }

    private static ParentJoin toDifferentialResult()
    {
        return new ParentJoin(COL_DIFFERENTIAL_RESULT_ID, SkylinePrismManager.getTableInfoDifferentialResult());
    }
}
