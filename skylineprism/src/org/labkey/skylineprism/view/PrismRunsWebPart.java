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

package org.labkey.skylineprism.view;

import org.jetbrains.annotations.NotNull;
import org.labkey.api.data.Container;
import org.labkey.api.util.DOM.Renderable;
import org.labkey.api.util.DateUtil;
import org.labkey.api.view.ActionURL;
import org.labkey.api.view.BaseWebPartFactory;
import org.labkey.api.view.HtmlView;
import org.labkey.api.view.Portal;
import org.labkey.api.view.ViewContext;
import org.labkey.api.view.WebPartView;
import org.labkey.skylineprism.SkylinePrismController;
import org.labkey.skylineprism.SkylinePrismManager;
import org.labkey.skylineprism.model.PrismContrast;
import org.labkey.skylineprism.model.PrismRun;

import java.util.List;

import static org.labkey.api.util.DOM.A;
import static org.labkey.api.util.DOM.Attribute.href;
import static org.labkey.api.util.DOM.Attribute.scope;
import static org.labkey.api.util.DOM.DIV;
import static org.labkey.api.util.DOM.LI;
import static org.labkey.api.util.DOM.TABLE;
import static org.labkey.api.util.DOM.TBODY;
import static org.labkey.api.util.DOM.TD;
import static org.labkey.api.util.DOM.TH;
import static org.labkey.api.util.DOM.THEAD;
import static org.labkey.api.util.DOM.TR;
import static org.labkey.api.util.DOM.UL;
import static org.labkey.api.util.DOM.at;
import static org.labkey.api.util.DOM.cl;

/** The folder's analysis runs, newest first, with links to their contrasts. */
public class PrismRunsWebPart extends HtmlView
{
    public static final String NAME = "Skyline-PRISM Results";

    public PrismRunsWebPart(@NotNull Container container)
    {
        super(NAME, render(container));
    }

    private static Renderable render(Container container)
    {
        List<PrismRun> runs = SkylinePrismManager.getRuns(container);
        if (runs.isEmpty())
        {
            return DIV("No Skyline-PRISM results have been imported into this folder. To import them, select the "
                    + "parameters.json of an output directory in the file browser, click Import Data, then choose Import PRISM results.");
        }
        return TABLE(cl("labkey-data-region-legacy", "labkey-show-borders"),
                THEAD(TR(
                        TH(at(scope, "col"), "Analysis run"),
                        TH(at(scope, "col"), "Skyline-PRISM version"),
                        TH(at(scope, "col"), "Processing date"),
                        TH(at(scope, "col"), "Samples"),
                        TH(at(scope, "col"), "Protein groups"),
                        TH(at(scope, "col"), "Contrasts"))),
                TBODY(runs.stream().map(run -> TR(
                        TD(A(at(href, url(SkylinePrismController.ShowRunAction.class, container, run.id())), run.name())),
                        TD(run.prismVersion()),
                        TD(run.processingDate() == null ? "" : DateUtil.formatDateTime(run.processingDate(), "yyyy-MM-dd HH:mm")),
                        TD(run.sampleCount() == null ? "" : String.valueOf(run.sampleCount())),
                        TD(run.proteinGroupCount() == null ? "" : String.valueOf(run.proteinGroupCount())),
                        TD(contrasts(container, run.id()))))));
    }

    private static Renderable contrasts(Container container, int runId)
    {
        List<PrismContrast> contrasts = SkylinePrismManager.getContrasts(runId);
        if (contrasts.isEmpty())
        {
            return DIV("None");
        }
        return UL(contrasts.stream().map(contrast -> LI(
                A(at(href, url(SkylinePrismController.ShowContrastAction.class, container, contrast.id())), contrast.name()),
                contrast.featureLevel() == null ? "" : " (" + contrast.featureLevel() + ")")));
    }

    private static ActionURL url(Class<? extends org.springframework.web.servlet.mvc.Controller> action, Container container, int id)
    {
        return new ActionURL(action, container).addParameter("id", id);
    }

    public static class Factory extends BaseWebPartFactory
    {
        public Factory()
        {
            super(NAME);
        }

        @Override
        public WebPartView<?> getWebPartView(@NotNull ViewContext portalCtx, @NotNull Portal.WebPart webPart)
        {
            return new PrismRunsWebPart(portalCtx.getContainer());
        }
    }
}
