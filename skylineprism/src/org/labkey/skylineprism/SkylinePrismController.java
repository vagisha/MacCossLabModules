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

import org.apache.commons.lang3.StringUtils;
import org.labkey.api.action.ApiResponse;
import org.labkey.api.action.ApiSimpleResponse;
import org.labkey.api.action.ApiUsageException;
import org.labkey.api.action.FormHandlerAction;
import org.labkey.api.action.MutatingApiAction;
import org.labkey.api.action.SimpleViewAction;
import org.labkey.api.action.SpringActionController;
import org.labkey.api.pipeline.PipeRoot;
import org.labkey.api.pipeline.PipelineService;
import org.labkey.api.pipeline.PipelineUrls;
import org.labkey.api.pipeline.PipelineValidationException;
import org.labkey.api.pipeline.browse.PipelinePathForm;
import org.labkey.api.query.QuerySettings;
import org.labkey.api.query.QueryView;
import org.labkey.api.security.RequiresPermission;
import org.labkey.api.security.permissions.InsertPermission;
import org.labkey.api.security.permissions.ReadPermission;
import org.labkey.api.view.ActionURL;
import org.labkey.api.view.NavTree;
import org.labkey.api.view.NotFoundException;
import org.labkey.skylineprism.importer.PrismImporter;
import org.labkey.skylineprism.pipeline.PrismImportJob;
import org.labkey.vfs.FileLike;
import org.springframework.validation.BindException;
import org.springframework.validation.Errors;
import org.springframework.web.servlet.ModelAndView;

import java.io.IOException;
import java.nio.file.Path;

public class SkylinePrismController extends SpringActionController
{
    private static final DefaultActionResolver _actionResolver = new DefaultActionResolver(SkylinePrismController.class);

    private static final String PAGE_TITLE_RUNS = "Skyline-PRISM Analysis Runs";
    private static final String NOT_A_SUBDIRECTORY = "The Skyline-PRISM output directory must be a subdirectory of the folder's file root.";

    public SkylinePrismController()
    {
        setActionResolver(_actionResolver);
    }

    @RequiresPermission(ReadPermission.class)
    public class BeginAction extends SimpleViewAction<Object>
    {
        @Override
        public ModelAndView getView(Object form, BindException errors)
        {
            SkylinePrismSchema schema = new SkylinePrismSchema(getUser(), getContainer());
            QuerySettings settings = schema.getSettings(getViewContext(), "AnalysisRuns", SkylinePrismSchema.TABLE_ANALYSIS_RUN);
            QueryView view = schema.createView(getViewContext(), settings, errors);
            view.setTitle(PAGE_TITLE_RUNS);
            return view;
        }

        @Override
        public void addNavTrail(NavTree root)
        {
            root.addChild(PAGE_TITLE_RUNS);
        }
    }

    /** The file browser's "Import PRISM results" action. The selected file is the parameters.json of an output directory. */
    @RequiresPermission(InsertPermission.class)
    public class ImportAction extends FormHandlerAction<PipelinePathForm>
    {
        @Override
        public void validateCommand(PipelinePathForm form, Errors errors)
        {
        }

        @Override
        public boolean handlePost(PipelinePathForm form, BindException errors)
        {
            FileLike file = form.getValidatedSingleFile(getContainer());
            if (!PrismImporter.PARAMETERS_JSON.equals(file.getName()))
            {
                errors.reject(ERROR_MSG, "Select the " + PrismImporter.PARAMETERS_JSON + " file of a Skyline-PRISM output directory.");
                return false;
            }
            try
            {
                queueImport(form.getPipeRoot(getContainer()), file.getParent());
            }
            catch (PipelineValidationException e)
            {
                errors.reject(ERROR_MSG, e.getMessage());
                return false;
            }
            return true;
        }

        @Override
        public ActionURL getSuccessURL(PipelinePathForm form)
        {
            return urlProvider(PipelineUrls.class).urlBegin(getContainer());
        }
    }

    /**
     * Queues the import of a Skyline-PRISM output directory. The path parameter is the directory's path in the folder's
     * file root, for example PRISM-Output. The response has the jobId of the pipeline job.
     */
    @RequiresPermission(InsertPermission.class)
    public class ImportApiAction extends MutatingApiAction<ImportForm>
    {
        @Override
        public void validateForm(ImportForm form, Errors errors)
        {
            if (StringUtils.isBlank(form.getPath()))
            {
                errors.reject(ERROR_MSG, "path is required");
            }
        }

        @Override
        public ApiResponse execute(ImportForm form, BindException errors) throws Exception
        {
            PipeRoot root = PipelineService.get().findPipelineRoot(getContainer());
            if (root == null)
            {
                throw new NotFoundException("Could not find a pipeline root for " + getContainer().getPath());
            }
            FileLike directory = root.resolvePathToFileLike(form.getPath());
            if (directory == null || !directory.isDirectory())
            {
                throw new NotFoundException("Could not find the directory " + form.getPath());
            }
            if (!directory.resolveChild(PrismImporter.PARAMETERS_JSON).isFile())
            {
                throw new ApiUsageException(form.getPath() + " has no " + PrismImporter.PARAMETERS_JSON);
            }
            PrismImportJob job;
            try
            {
                job = queueImport(root, directory);
            }
            catch (PipelineValidationException e)
            {
                throw new ApiUsageException(e);
            }
            ApiSimpleResponse response = new ApiSimpleResponse();
            response.put("jobId", PipelineService.get().getJobId(getUser(), getContainer(), job.getJobGUID()));
            response.put("path", job.getDirectoryPath());
            return response;
        }
    }

    public static class ImportForm
    {
        private String _path;

        public String getPath()
        {
            return _path;
        }

        public void setPath(String path)
        {
            _path = path;
        }
    }

    private PrismImportJob queueImport(PipeRoot root, FileLike directory) throws PipelineValidationException
    {
        String path;
        try
        {
            // The real path has the case of the directory on disk, so "prism-output" and "PRISM-Output" on Windows are one AnalysisRun.
            Path rootPath = root.getRootNioPath().toRealPath();
            Path directoryPath = directory.toNioPathForRead().toRealPath();
            if (!directoryPath.startsWith(rootPath))
            {
                throw new PipelineValidationException(NOT_A_SUBDIRECTORY);
            }
            path = rootPath.relativize(directoryPath).toString().replace('\\', '/');
        }
        catch (IOException e)
        {
            throw new PipelineValidationException("Could not read the directory " + directory.getName() + ". " + e.getMessage());
        }
        if (StringUtils.isEmpty(path))
        {
            throw new PipelineValidationException(NOT_A_SUBDIRECTORY);
        }
        PrismImportJob job = new PrismImportJob(getViewBackgroundInfo(), root, path);
        PipelineService.get().queueJob(job);
        return job;
    }
}
