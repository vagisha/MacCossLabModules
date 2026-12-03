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
import org.jetbrains.annotations.Nullable;
import org.junit.Assert;
import org.junit.Test;
import org.labkey.api.data.ColumnInfo;
import org.labkey.api.data.DataColumn;
import org.labkey.api.data.RenderContext;
import org.labkey.api.view.template.ClientDependency;
import org.labkey.api.writer.HtmlWriter;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.labkey.api.util.DOM.A;
import static org.labkey.api.util.DOM.Attribute.aria_expanded;
import static org.labkey.api.util.DOM.Attribute.hidden;
import static org.labkey.api.util.DOM.Attribute.href;
import static org.labkey.api.util.DOM.Attribute.style;
import static org.labkey.api.util.DOM.DIV;
import static org.labkey.api.util.DOM.SPAN;
import static org.labkey.api.util.DOM.at;
import static org.labkey.api.util.DOM.cl;

/**
 * Displays the genes of an enrichment term, which Skyline-PRISM writes as one value with a semicolon between the names.
 * A grid cell has the first names separated by commas, and a "(+N more)" link at the end that displays the others. An
 * export has every name.
 */
public class GeneListDisplayColumn extends DataColumn
{
    private static final String FILE_SEPARATOR = ";";
    private static final String DISPLAY_SEPARATOR = ", ";
    private static final int GENES_SHOWN = 10;
    // The cell wraps at this width, so a long list does not widen the grid.
    private static final String CELL_STYLE = "max-width: 24em; white-space: normal";
    private static final String LINK_CLASS = "labkey-link";
    // The classes that geneList.js finds the link and the hidden names by.
    private static final String TOGGLE_CLASS = "skylineprism-gene-toggle";
    private static final String REST_CLASS = "skylineprism-gene-rest";
    private static final String SCRIPT = "skylineprism/js/geneList.js";

    public GeneListDisplayColumn(ColumnInfo column)
    {
        super(column);
    }

    /** @return the names in the value, without empty ones */
    static List<String> genes(@Nullable Object value)
    {
        if (value == null)
        {
            return List.of();
        }
        return Arrays.stream(value.toString().split(FILE_SEPARATOR)).map(String::trim).filter(name -> !name.isEmpty()).toList();
    }

    @Override
    public void renderGridCellContents(RenderContext ctx, HtmlWriter out)
    {
        List<String> genes = genes(getValue(ctx));
        if (genes.isEmpty())
        {
            return;
        }
        int shown = Math.min(GENES_SHOWN, genes.size());
        int more = genes.size() - shown;
        // geneList.js displays the hidden names and changes the text of the link when the link is clicked.
        DIV(at(style, CELL_STYLE),
                String.join(DISPLAY_SEPARATOR, genes.subList(0, shown)),
                more == 0 ? null : SPAN(cl(REST_CLASS).at(hidden, "hidden"),
                        DISPLAY_SEPARATOR + String.join(DISPLAY_SEPARATOR, genes.subList(shown, genes.size()))),
                more == 0 ? null : " ",
                more == 0 ? null : A(cl(LINK_CLASS, TOGGLE_CLASS).at(href, "#", aria_expanded, "false")
                        .data("more", "(+" + more + " more)").data("fewer", "(show fewer)"), "(+" + more + " more)")
        ).appendTo(out);
    }

    @Override
    public @NotNull Set<ClientDependency> getClientDependencies()
    {
        return Set.of(ClientDependency.fromPath(SCRIPT));
    }

    @Override
    public Object getDisplayValue(RenderContext ctx)
    {
        List<String> genes = genes(getValue(ctx));
        return genes.isEmpty() ? null : String.join(DISPLAY_SEPARATOR, genes);
    }

    public static class TestCase extends Assert
    {
        @Test
        public void testGenes()
        {
            assertEquals("The names should be split at each semicolon", List.of("ALB", "TF", "APOA1"), genes("ALB;TF;APOA1"));
            assertEquals("Spaces around a name and empty names should be left out", List.of("ALB", "TF"), genes(" ALB ;;TF; "));
            assertEquals("One name should be a list of one", List.of("ALB"), genes("ALB"));
            assertTrue("A missing value should have no names", genes(null).isEmpty());
            assertTrue("An empty value should have no names", genes("").isEmpty());
        }
    }
}
