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
import org.jetbrains.annotations.Nullable;
import org.labkey.api.data.ActionButton;
import org.labkey.api.data.ButtonBar;
import org.labkey.api.data.DataRegion;
import org.labkey.api.data.Sort;
import org.labkey.api.query.QuerySettings;
import org.labkey.api.query.QueryView;
import org.labkey.api.security.permissions.DeletePermission;
import org.labkey.api.util.HtmlString;
import org.labkey.api.view.ActionURL;
import org.labkey.api.view.BaseWebPartFactory;
import org.labkey.api.view.DataView;
import org.labkey.api.view.Portal;
import org.labkey.api.view.ViewContext;
import org.labkey.api.view.WebPartView;
import org.labkey.skylineprism.SkylinePrismController;
import org.labkey.skylineprism.SkylinePrismSchema;
import org.springframework.validation.Errors;

/**
 * A grid of the folder's analysis runs, newest first, with links to their contrasts. A user who can delete selects
 * runs in the grid and deletes them with the Delete button.
 */
public class PrismRunsWebPart extends QueryView
{
    public static final String NAME = "Skyline-PRISM Results";
    private static final String DATA_REGION_NAME = "PrismRuns";
    private static final String NO_RUNS_MESSAGE = "No Skyline-PRISM results to show. To import an output directory, select its "
            + "parameters.json in the file browser, click Import Data, then choose Import PRISM results.";
    private static final String CONFIRM_DELETE_ONE = "Delete the selected analysis run and its contrasts? The files in the file root are not deleted.";
    private static final String CONFIRM_DELETE_MANY = "Delete the selected analysis runs and their contrasts? The files in the file root are not deleted.";

    public PrismRunsWebPart(@NotNull ViewContext context, @Nullable Errors errors)
    {
        super(new SkylinePrismSchema(context.getUser(), context.getContainer()), null, errors);
        QuerySettings settings = getSchema().getSettings(context, DATA_REGION_NAME, SkylinePrismSchema.TABLE_ANALYSIS_RUN);
        settings.setBaseSort(new Sort("-ProcessingDate"));
        setSettings(settings);
        setTitle(NAME);
        setFrame(FrameType.PORTAL);
        setButtonBarPosition(DataRegion.ButtonBarPosition.TOP);
        setShowDetailsColumn(false);
        setShowUpdateColumn(false);
        setShowInsertNewButton(false);
        setShowImportDataButton(false);
        setShowDeleteButton(false);
        setShowRecordSelectors(context.getContainer().hasPermission(context.getUser(), DeletePermission.class));
    }

    @Override
    protected void populateButtonBar(DataView view, ButtonBar bar)
    {
        super.populateButtonBar(view, bar);
        // The form of the grid is posted with the selected rows, and the action returns to the page the grid is on.
        ActionURL url = new ActionURL(SkylinePrismController.DeleteRunAction.class, getContainer())
                .addReturnUrl(getViewContext().getActionURL());
        ActionButton delete = new ActionButton(url, "Delete");
        delete.setActionType(ActionButton.Action.POST);
        delete.setIconCls("trash");
        delete.setDisplayPermission(DeletePermission.class);
        delete.setRequiresSelection(true, CONFIRM_DELETE_ONE, CONFIRM_DELETE_MANY);
        bar.add(delete);
    }

    @Override
    public DataView createDataView()
    {
        DataView view = super.createDataView();
        view.getDataRegion().setNoRowsMessage(HtmlString.of(NO_RUNS_MESSAGE));
        return view;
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
            return new PrismRunsWebPart(portalCtx, null);
        }
    }
}
