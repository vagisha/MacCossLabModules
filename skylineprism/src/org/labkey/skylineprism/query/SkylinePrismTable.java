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

package org.labkey.skylineprism.query;

import org.jetbrains.annotations.NotNull;
import org.labkey.api.data.ContainerFilter;
import org.labkey.api.data.ContainerForeignKey;
import org.labkey.api.data.ForeignKey;
import org.labkey.api.data.SQLFragment;
import org.labkey.api.data.TableInfo;
import org.labkey.api.query.FieldKey;
import org.labkey.api.query.FilteredTable;
import org.labkey.api.query.QueryForeignKey;
import org.labkey.api.query.UserIdQueryForeignKey;
import org.labkey.skylineprism.SkylinePrismSchema;

import java.util.ArrayList;
import java.util.List;

/**
 * A table of the skylineprism schema, filtered to the rows of the current folder. Only AnalysisRun has a Container
 * column, so every other table is joined to AnalysisRun through the foreign keys named in its ParentJoin list.
 */
public class SkylinePrismTable extends FilteredTable<SkylinePrismSchema>
{
    private static final String TABLE_ALIAS = "X";
    private static final String JOIN_ALIAS_PREFIX = "J";
    private static final String CONTAINER = "Container";
    private static final String ID = "Id";

    /** A foreign key column and the parent table whose Id it references. */
    public record ParentJoin(@NotNull String fkColumn, @NotNull TableInfo parentTable) {}

    private final List<ParentJoin> _joins;

    /**
     * @param joins the path from this table to AnalysisRun, nearest parent first. Empty for AnalysisRun.
     */
    public SkylinePrismTable(@NotNull TableInfo table, @NotNull SkylinePrismSchema schema, ContainerFilter cf, @NotNull List<ParentJoin> joins)
    {
        super(table, schema, cf);
        _joins = List.copyOf(joins);
        wrapAllColumns(true);
        addQueryForeignKeys();
    }

    @Override
    protected void applyContainerFilter(ContainerFilter filter)
    {
        // The filter is applied in getFromSQL(), where the joins to AnalysisRun are available.
    }

    @Override
    @NotNull
    public SQLFragment getFromSQL(String alias)
    {
        SQLFragment sql = new SQLFragment("(SELECT " + TABLE_ALIAS + ".* FROM ");
        sql.append(super.getFromSQL(TABLE_ALIAS));
        String parentAlias = TABLE_ALIAS;
        for (int i = 0; i < _joins.size(); i++)
        {
            ParentJoin join = _joins.get(i);
            String joinAlias = JOIN_ALIAS_PREFIX + (i + 1);
            sql.append(" INNER JOIN ").append(join.parentTable(), joinAlias);
            sql.append(" ON ").append(joinAlias).append(".").append(ID);
            sql.append(" = ").append(parentAlias).append(".").append(join.fkColumn());
            parentAlias = joinAlias;
        }
        if (getContainerFilter() != ContainerFilter.getUnsafeEverythingFilter())
        {
            sql.append(" WHERE ");
            sql.append(getContainerFilter().getSQLFragment(getSchema(), new SQLFragment(parentAlias + "." + CONTAINER)));
        }
        sql.append(") ").append(alias);
        return sql;
    }

    @Override
    public FieldKey getContainerFieldKey()
    {
        List<String> parts = new ArrayList<>();
        _joins.forEach(join -> parts.add(join.fkColumn()));
        parts.add(CONTAINER);
        return FieldKey.fromParts(parts);
    }

    /** Points each lookup at the query schema's version of its target table, so the lookup has a folder and a user. */
    private void addQueryForeignKeys()
    {
        for (var column : getMutableColumns())
        {
            ForeignKey fk = column.getFk();
            if (fk != null && SkylinePrismSchema.SCHEMA_NAME.equalsIgnoreCase(fk.getLookupSchemaName()))
            {
                column.setFk(QueryForeignKey.from(getUserSchema(), getContainerFilter())
                        .to(fk.getLookupTableName(), fk.getLookupColumnName(), fk.getLookupDisplayName()));
            }
            else if (CONTAINER.equalsIgnoreCase(column.getName()))
            {
                column.setFk(new ContainerForeignKey(getUserSchema()));
            }
            else if ("CreatedBy".equalsIgnoreCase(column.getName()) || "ModifiedBy".equalsIgnoreCase(column.getName()))
            {
                column.setFk(new UserIdQueryForeignKey(getUserSchema(), true));
            }
        }
    }
}
