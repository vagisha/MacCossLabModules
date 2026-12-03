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

import org.labkey.api.data.ColumnInfo;
import org.labkey.api.data.DataColumn;
import org.labkey.api.data.RenderContext;
import org.labkey.api.view.ActionURL;
import org.labkey.api.writer.HtmlWriter;
import org.labkey.skylineprism.SkylinePrismController;
import org.labkey.skylineprism.SkylinePrismManager;
import org.labkey.skylineprism.model.PrismContrast;

import java.util.List;

import static org.labkey.api.util.DOM.A;
import static org.labkey.api.util.DOM.Attribute.href;
import static org.labkey.api.util.DOM.DIV;
import static org.labkey.api.util.DOM.at;

/**
 * Displays the contrasts of an analysis run, one on a line, each a link to the contrast's page followed by its
 * feature level. The column's value is the run's Id. An export has the names of the contrasts.
 */
public class ContrastListDisplayColumn extends DataColumn
{
    private static final String EXPORT_SEPARATOR = ", ";

    public ContrastListDisplayColumn(ColumnInfo column)
    {
        super(column);
    }

    private List<PrismContrast> contrasts(RenderContext ctx)
    {
        return getValue(ctx) instanceof Number runId ? SkylinePrismManager.getContrasts(runId.intValue()) : List.of();
    }

    @Override
    public void renderGridCellContents(RenderContext ctx, HtmlWriter out)
    {
        for (PrismContrast contrast : contrasts(ctx))
        {
            ActionURL url = new ActionURL(SkylinePrismController.ShowContrastAction.class, ctx.getContainer()).addParameter("id", contrast.id());
            DIV(A(at(href, url), contrast.name()), contrast.featureLevel() == null ? null : " (" + contrast.featureLevel() + ")").appendTo(out);
        }
    }

    @Override
    public Object getDisplayValue(RenderContext ctx)
    {
        List<PrismContrast> contrasts = contrasts(ctx);
        return contrasts.isEmpty() ? null : String.join(EXPORT_SEPARATOR, contrasts.stream().map(PrismContrast::name).toList());
    }

    @Override
    public boolean isSortable()
    {
        return false;
    }

    @Override
    public boolean isFilterable()
    {
        return false;
    }
}
