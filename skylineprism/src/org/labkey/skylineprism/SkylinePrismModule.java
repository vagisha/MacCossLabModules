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
import org.labkey.api.data.ContainerManager;
import org.labkey.api.module.DefaultModule;
import org.labkey.api.module.ModuleContext;
import org.labkey.api.pipeline.PipelineService;
import org.labkey.api.view.WebPartFactory;
import org.labkey.skylineprism.importer.PrismCsvReader;
import org.labkey.skylineprism.importer.PrismImporter;
import org.labkey.skylineprism.importer.PrismOutputParser;
import org.labkey.skylineprism.importer.PrismParquetReader;
import org.labkey.skylineprism.pipeline.PrismPipelineProvider;
import org.labkey.skylineprism.query.GeneListDisplayColumn;
import org.labkey.skylineprism.view.PrismRunsWebPart;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public class SkylinePrismModule extends DefaultModule
{
    public static final String NAME = "SkylinePrism";
    public static final String CONTROLLER_NAME = "skylineprism";

    @Override
    public String getName()
    {
        return NAME;
    }

    @Override
    public @Nullable Double getSchemaVersion()
    {
        return 26.000;
    }

    @Override
    public boolean hasScripts()
    {
        return true;
    }

    @Override
    @NotNull
    protected Collection<WebPartFactory> createWebPartFactories()
    {
        return List.of(new PrismRunsWebPart.Factory());
    }

    @Override
    protected void init()
    {
        addController(CONTROLLER_NAME, SkylinePrismController.class);
        SkylinePrismSchema.register(this);
    }

    @Override
    public void doStartup(ModuleContext moduleContext)
    {
        ContainerManager.addContainerListener(new SkylinePrismContainerListener());
        PipelineService.get().registerPipelineProvider(new PrismPipelineProvider(this));
    }

    @Override
    public @NotNull Set<Class<?>> getUnitTests()
    {
        return Set.of(
                PrismCsvReader.TestCase.class,
                PrismOutputParser.TestCase.class,
                GeneListDisplayColumn.TestCase.class,
                PrismParameterSummary.TestCase.class
        );
    }

    @Override
    public @NotNull Set<Class<?>> getIntegrationTests()
    {
        return Set.of(
                PrismImporter.IntegrationTestCase.class,
                SkylinePrismManager.TestCase.class,
                PrismParquetReader.TestCase.class
        );
    }

    @Override
    @NotNull
    public Set<String> getSchemaNames()
    {
        return Collections.singleton(SkylinePrismSchema.SCHEMA_NAME);
    }
}
