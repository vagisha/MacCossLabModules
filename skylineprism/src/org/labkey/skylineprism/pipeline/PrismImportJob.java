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

import org.jetbrains.annotations.NotNull;
import org.labkey.api.pipeline.PipeRoot;
import org.labkey.api.pipeline.PipelineJob;
import org.labkey.api.util.FileUtil;
import org.labkey.api.util.URLHelper;
import org.labkey.api.view.ActionURL;
import org.labkey.api.view.ViewBackgroundInfo;
import org.labkey.skylineprism.SkylinePrismController;
import org.labkey.skylineprism.importer.PrismImporter;
import org.labkey.vfs.FileLike;

/** Imports one Skyline-PRISM output directory into the skylineprism tables. */
public class PrismImportJob extends PipelineJob
{
    private String _directoryPath;

    // For serialization
    protected PrismImportJob()
    {
    }

    /**
     * @param directoryPath the path of the output directory relative to the pipeline root, with / as the separator
     */
    public PrismImportJob(ViewBackgroundInfo info, @NotNull PipeRoot root, @NotNull String directoryPath)
    {
        super(PrismPipelineProvider.NAME, info, root);
        _directoryPath = directoryPath;
        // The log file is written next to the output directory, not in it. Skyline-PRISM owns the contents of the directory.
        FileLike directory = root.resolvePathToFileLike(directoryPath);
        setLogFile(directory.getParent().resolveChild(FileUtil.makeFileNameWithTimestamp(directory.getName() + "-prism-import", "log")));
    }

    public String getDirectoryPath()
    {
        return _directoryPath;
    }

    @Override
    public void run()
    {
        setStatus(TaskStatus.running);
        try
        {
            FileLike directory = getPipeRoot().resolvePathToFileLike(_directoryPath);
            getLogger().info("Importing Skyline-PRISM results from {}", _directoryPath);
            new PrismImporter(getContainer(), getUser(), getLogger()).importDirectory(directory.toNioPathForRead(), _directoryPath);
            getLogger().info("Import complete");
            setStatus(TaskStatus.complete);
        }
        catch (Exception e)
        {
            getLogger().error("Import of " + _directoryPath + " failed", e);
            setStatus(TaskStatus.error);
        }
    }

    @Override
    public URLHelper getStatusHref()
    {
        return new ActionURL(SkylinePrismController.BeginAction.class, getContainer());
    }

    @Override
    public String getDescription()
    {
        return "Import Skyline-PRISM results from " + _directoryPath;
    }
}
