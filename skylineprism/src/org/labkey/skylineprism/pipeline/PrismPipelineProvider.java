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

package org.labkey.skylineprism.pipeline;

import org.labkey.api.module.Module;
import org.labkey.api.pipeline.PipeRoot;
import org.labkey.api.pipeline.PipelineDirectory;
import org.labkey.api.pipeline.PipelineProvider;
import org.labkey.api.security.permissions.InsertPermission;
import org.labkey.api.view.ViewContext;
import org.labkey.skylineprism.SkylinePrismController;
import org.labkey.skylineprism.importer.PrismImporter;
import org.labkey.vfs.FileLike;

import java.io.File;

/** Adds "Import PRISM results" to the file browser for the parameters.json of a Skyline-PRISM output directory. */
public class PrismPipelineProvider extends PipelineProvider
{
    public static final String NAME = "Skyline-PRISM";
    private static final String ACTION_LABEL = "Import PRISM results";

    public PrismPipelineProvider(Module owningModule)
    {
        super(NAME, owningModule);
    }

    @Override
    public void updateFileProperties(ViewContext context, PipeRoot pr, PipelineDirectory directory, boolean includeAll)
    {
        if (!context.getContainer().hasPermission(context.getUser(), InsertPermission.class))
        {
            return;
        }
        String actionId = createActionId(SkylinePrismController.ImportAction.class, ACTION_LABEL);
        addAction(actionId, SkylinePrismController.ImportAction.class, ACTION_LABEL, directory,
                directory.listPaths(new ParametersFileFilter()), false, false, includeAll);
    }

    private static class ParametersFileFilter extends FileEntryFilter
    {
        @Override
        public boolean accept(File file)
        {
            return PrismImporter.PARAMETERS_JSON.equals(file.getName());
        }

        @Override
        public boolean test(FileLike file)
        {
            return PrismImporter.PARAMETERS_JSON.equals(file.getName());
        }
    }
}
