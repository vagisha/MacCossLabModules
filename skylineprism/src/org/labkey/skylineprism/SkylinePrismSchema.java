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
import org.labkey.api.data.JdbcType;
import org.labkey.api.data.SQLFragment;
import org.labkey.api.data.TableInfo;
import org.labkey.api.module.Module;
import org.labkey.api.query.DefaultSchema;
import org.labkey.api.query.DetailsURL;
import org.labkey.api.query.ExprColumn;
import org.labkey.api.query.FieldKey;
import org.labkey.api.query.QuerySchema;
import org.labkey.api.query.UserSchema;
import org.labkey.api.security.User;
import org.labkey.api.view.ActionURL;
import org.springframework.web.servlet.mvc.Controller;
import org.labkey.skylineprism.query.ContrastListDisplayColumn;
import org.labkey.skylineprism.query.GeneListDisplayColumn;
import org.labkey.skylineprism.query.SkylinePrismTable;
import org.labkey.skylineprism.query.SkylinePrismTable.ParentJoin;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

public class SkylinePrismSchema extends UserSchema
{
    public static final String SCHEMA_NAME = "skylineprism";
    private static final String SCHEMA_DESCRIPTION = "Results imported from Skyline-PRISM output directories";

    public static final String TABLE_ANALYSIS_RUN = "AnalysisRun";
    public static final String TABLE_ANALYSIS_INPUT = "AnalysisInput";
    public static final String TABLE_SAMPLE = "Sample";
    public static final String TABLE_SAMPLE_ANNOTATION = "SampleAnnotation";
    public static final String TABLE_PROTEIN_GROUP = "ProteinGroup";
    public static final String TABLE_PROTEIN_ABUNDANCE = "ProteinAbundance";
    public static final String TABLE_CONTRAST = "Contrast";
    public static final String TABLE_DIFFERENTIAL_RESULT = "DifferentialResult";
    public static final String TABLE_SAMPLE_VALUE = "SampleValue";
    public static final String TABLE_ENRICHMENT_TERM = "EnrichmentTerm";

    private static final String COL_ANALYSIS_RUN_ID = "AnalysisRunId";
    private static final String COL_SAMPLE_ID = "SampleId";
    private static final String COL_PROTEIN_GROUP_ID = "ProteinGroupId";
    private static final String COL_CONTRAST_ID = "ContrastId";
    private static final String COL_DIFFERENTIAL_RESULT_ID = "DifferentialResultId";
    private static final String COL_ID = "Id";
    private static final String COL_NAME = "Name";
    private static final String COL_FEATURE_ID = "FeatureId";
    public static final String COL_SKYLINE_PROTEIN = "SkylineProtein";
    public static final String COL_ABS_LOG2FC = "AbsLog2Fc";
    private static final String COL_GENES = "Genes";
    private static final String COL_CONTRASTS = "Contrasts";
    public static final String COL_SKYLINE_DOCUMENT = "SkylineDocument";
    private static final String PARAM_ID = "id";

    public static final String TARGETEDMS_CONTROLLER = "targetedms";
    public static final String TARGETEDMS_PROTEIN_ACTION = "showProtein";
    private static final String TARGETEDMS_DOCUMENT_ACTION = "showPrecursorList";

    private static final Set<String> TABLE_NAMES = new CaseInsensitiveTreeSet(List.of(
            TABLE_ANALYSIS_RUN, TABLE_ANALYSIS_INPUT, TABLE_SAMPLE, TABLE_SAMPLE_ANNOTATION, TABLE_PROTEIN_GROUP,
            TABLE_PROTEIN_ABUNDANCE, TABLE_CONTRAST, TABLE_DIFFERENTIAL_RESULT, TABLE_SAMPLE_VALUE, TABLE_ENRICHMENT_TERM));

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
            SkylinePrismTable table = new SkylinePrismTable(SkylinePrismManager.getTableInfoAnalysisRun(), this, cf, List.of());
            setDetailsURL(table, COL_NAME, SkylinePrismController.ShowRunAction.class);
            // The run's Id again, displayed as the list of the run's contrasts.
            var contrasts = table.wrapColumn(COL_CONTRASTS, table.getRealTable().getColumn(COL_ID));
            contrasts.setLabel(COL_CONTRASTS);
            contrasts.setHidden(false);
            contrasts.setKeyField(false);
            contrasts.setDisplayColumnFactory(ContrastListDisplayColumn::new);
            table.addColumn(contrasts);
            table.setDefaultVisibleColumns(Stream.of(COL_NAME, "PrismVersion", "ProcessingDate", "SampleCount", "ProteinGroupCount",
                    COL_CONTRASTS, "Created").map(FieldKey::fromParts).toList());
            return table;
        }
        if (TABLE_ANALYSIS_INPUT.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoAnalysisInput(), this, cf, List.of(toAnalysisRun()));
        }
        if (TABLE_SAMPLE.equalsIgnoreCase(name))
        {
            SkylinePrismTable table = new SkylinePrismTable(SkylinePrismManager.getTableInfoSample(), this, cf, List.of(toAnalysisRun()));
            addTargetedMSLink(table, COL_SKYLINE_DOCUMENT, "Skyline Document", TARGETEDMS_DOCUMENT_ACTION,
                    SkylinePrismManager.skylineDocumentSql(ExprColumn.STR_TABLE_ALIAS, "Id"),
                    SkylinePrismManager.skylineDocumentSql(ExprColumn.STR_TABLE_ALIAS, "FileName"));
            return table;
        }
        if (TABLE_SAMPLE_ANNOTATION.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoSampleAnnotation(), this, cf, List.of(toSample(), toAnalysisRun()));
        }
        if (TABLE_PROTEIN_GROUP.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoProteinGroup(), this, cf, List.of(toAnalysisRun()));
        }
        if (TABLE_PROTEIN_ABUNDANCE.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoProteinAbundance(), this, cf,
                    List.of(toProteinGroup(), toAnalysisRun()));
        }
        if (TABLE_CONTRAST.equalsIgnoreCase(name))
        {
            SkylinePrismTable table = new SkylinePrismTable(SkylinePrismManager.getTableInfoContrast(), this, cf, List.of(toAnalysisRun()));
            setDetailsURL(table, COL_NAME, SkylinePrismController.ShowContrastAction.class);
            setDetailsURL(table, COL_ANALYSIS_RUN_ID, SkylinePrismController.ShowRunAction.class, COL_ANALYSIS_RUN_ID);
            return table;
        }
        if (TABLE_DIFFERENTIAL_RESULT.equalsIgnoreCase(name))
        {
            SkylinePrismTable table = new SkylinePrismTable(SkylinePrismManager.getTableInfoDifferentialResult(), this, cf,
                    List.of(toContrast(), toAnalysisRun()));
            setDetailsURL(table, COL_FEATURE_ID, SkylinePrismController.ShowFeatureAction.class);
            setDetailsURL(table, COL_CONTRAST_ID, SkylinePrismController.ShowContrastAction.class, COL_CONTRAST_ID);
            // Skyline-PRISM's hit rule tests the size of the change in either direction, and a grid filter takes one column.
            ExprColumn absLog2Fc = new ExprColumn(table, COL_ABS_LOG2FC, new SQLFragment("ABS(" + ExprColumn.STR_TABLE_ALIAS + ".Log2Fc)"),
                    JdbcType.DOUBLE);
            absLog2Fc.setLabel("Absolute Log2 Fc");
            absLog2Fc.setHidden(true);
            absLog2Fc.setFormat("0.###");
            table.addColumn(absLog2Fc);
            addTargetedMSLink(table, COL_SKYLINE_PROTEIN, "Skyline Protein", TARGETEDMS_PROTEIN_ACTION,
                    SkylinePrismManager.skylineProteinSql(ExprColumn.STR_TABLE_ALIAS, "Id"),
                    SkylinePrismManager.skylineProteinSql(ExprColumn.STR_TABLE_ALIAS, "Label"));
            return table;
        }
        if (TABLE_SAMPLE_VALUE.equalsIgnoreCase(name))
        {
            return new SkylinePrismTable(SkylinePrismManager.getTableInfoSampleValue(), this, cf,
                    List.of(toDifferentialResult(), toContrast(), toAnalysisRun()));
        }
        if (TABLE_ENRICHMENT_TERM.equalsIgnoreCase(name))
        {
            SkylinePrismTable table = new SkylinePrismTable(SkylinePrismManager.getTableInfoEnrichmentTerm(), this, cf,
                    List.of(toContrast(), toAnalysisRun()));
            table.getMutableColumnOrThrow(COL_GENES).setDisplayColumnFactory(GeneListDisplayColumn::new);
            setDetailsURL(table, COL_CONTRAST_ID, SkylinePrismController.ShowContrastAction.class, COL_CONTRAST_ID);
            return table;
        }
        return null;
    }

    @Override
    public @NotNull Set<String> getTableNames()
    {
        return TABLE_NAMES;
    }

    /** Links a column to an action of this module that takes the row's Id. */
    private void setDetailsURL(SkylinePrismTable table, String column, Class<? extends Controller> action)
    {
        setDetailsURL(table, column, action, COL_ID);
    }

    /** Links a column to an action of this module, in the row's folder, that takes the value of idColumn. */
    private void setDetailsURL(SkylinePrismTable table, String column, Class<? extends Controller> action, String idColumn)
    {
        DetailsURL url = new DetailsURL(new ActionURL(action, getContainer()), PARAM_ID, FieldKey.fromParts(idColumn));
        url.setContainerContext(table.getContainerContext());
        table.getMutableColumnOrThrow(column).setURL(url);
    }

    /**
     * Adds a column that links to a targetedms page in the row's folder. The link is resolved by query each time the table is displayed.
     * A hidden column named name + "Id" holds the id of the targetedms row.
     */
    private void addTargetedMSLink(SkylinePrismTable table, String name, String label, String targetedMSAction, SQLFragment idSql,
                                   SQLFragment displaySql)
    {
        ExprColumn idColumn = new ExprColumn(table, name + COL_ID, idSql, JdbcType.BIGINT);
        idColumn.setHidden(true);
        table.addColumn(idColumn);
        ExprColumn displayColumn = new ExprColumn(table, name, displaySql, JdbcType.VARCHAR);
        displayColumn.setLabel(label);
        DetailsURL url = new DetailsURL(new ActionURL(TARGETEDMS_CONTROLLER, targetedMSAction, getContainer()), PARAM_ID,
                FieldKey.fromParts(name + COL_ID));
        url.setContainerContext(table.getContainerContext());
        displayColumn.setURL(url);
        table.addColumn(displayColumn);
    }

    private static ParentJoin toAnalysisRun()
    {
        return new ParentJoin(COL_ANALYSIS_RUN_ID, SkylinePrismManager.getTableInfoAnalysisRun());
    }

    private static ParentJoin toSample()
    {
        return new ParentJoin(COL_SAMPLE_ID, SkylinePrismManager.getTableInfoSample());
    }

    private static ParentJoin toProteinGroup()
    {
        return new ParentJoin(COL_PROTEIN_GROUP_ID, SkylinePrismManager.getTableInfoProteinGroup());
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
