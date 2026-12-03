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

package org.labkey.test.tests.skylineprism;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.experimental.categories.Category;
import org.labkey.remoteapi.CommandException;
import org.labkey.remoteapi.SimplePostCommand;
import org.labkey.remoteapi.query.Filter;
import org.labkey.remoteapi.query.SelectRowsCommand;
import org.labkey.test.BaseWebDriverTest;
import org.labkey.test.Locator;
import org.labkey.test.TestFileUtils;
import org.labkey.test.categories.External;
import org.labkey.test.categories.MacCossLabModules;
import org.labkey.test.util.APIContainerHelper;
import org.labkey.test.util.DataRegionTable;
import org.labkey.test.util.LogMethod;
import org.labkey.test.util.PortalHelper;
import org.labkey.test.util.core.webdav.WebDavUploadHelper;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * Imports a Skyline-PRISM output directory with a two-group contrast from the file browser, then a trend contrast
 * from the import API, and checks the web part, the run, contrast and feature pages, and deleting the run.
 */
@Category({External.class, MacCossLabModules.class})
@BaseWebDriverTest.ClassTimeout(minutes = 10)
public class SkylinePrismTest extends BaseWebDriverTest
{
    private static final String PROJECT_NAME = "SkylinePrismTest" + TRICKY_CHARACTERS_FOR_PROJECT_NAMES;
    private static final String MODULE_NAME = "SkylinePrism";
    private static final String WEB_PART_NAME = "Skyline-PRISM Results";
    private static final String SAMPLE_DATA = "SkylinePrism/Cohort-Output";
    private static final String DIRECTORY = "Cohort-Output";
    private static final String DELETE_DIRECTORY = "Cohort-Output-Delete";
    private static final String TWO_GROUP_QUANT = "quant-Treated-vs-Control";
    private static final String TREND_QUANT = "quant-trend-over-Week";
    private static final String TWO_GROUP_CONTRAST = "Treated vs Control by Condition";
    private static final String TREND_CONTRAST = "trend over Week";
    private static final String IMPORT_ACTION = "Import PRISM results";
    private static final String RUNS_GRID = "PrismRuns";

    /** The file browser import and the import API request in doSetup. */
    private static final int SETUP_JOBS = 2;
    private static final int SAMPLE_COUNT = 192;
    private static final int FEATURE_COUNT = 51;
    private static final int TWO_GROUP_SAMPLE_COUNT = 160;

    private static final Locator VOLCANO_PLOT = Locator.id("skylineprismVolcanoPlot").childTag("svg");
    private static final Locator ABUNDANCE_PLOT = Locator.id("skylineprismAbundancePlot").childTag("svg");
    private static final Locator TREND_PLOT = Locator.id("skylineprismTrendPlot").childTag("svg");
    private static final Locator TREND_PLOT_LEGEND = Locator.css("#skylineprismTrendPlot svg .legend");
    private static final Locator TREND_COLOR_BY = Locator.id("skylineprismTrendColorBy");
    private static final Locator ALL_RESULTS_LINK = Locator.linkWithText("View all " + FEATURE_COUNT + " results");

    @BeforeClass
    public static void setupProject() throws IOException
    {
        SkylinePrismTest init = getCurrentTest();
        init.doSetup();
    }

    @LogMethod
    private void doSetup() throws IOException
    {
        _containerHelper.createProject(PROJECT_NAME, null);
        _containerHelper.enableModule(MODULE_NAME);
        goToProjectHome();
        new PortalHelper(this).addWebPart(WEB_PART_NAME);

        File sampleData = TestFileUtils.getSampleData(SAMPLE_DATA);
        uploadOutputDirectory(DIRECTORY, new File(sampleData, TWO_GROUP_QUANT));
        goToModule("FileContent");
        _fileBrowserHelper.importFile(DIRECTORY + "/parameters.json", IMPORT_ACTION);
        waitForPipelineJobsToComplete(SETUP_JOBS - 1, false);

        // Skyline-PRISM keeps one contrast at a time in quant, so the trend replaces the two-group files it writes.
        uploadQuant(DIRECTORY, new File(sampleData, TREND_QUANT));
        importWithApi(DIRECTORY);
        waitForPipelineJobsToComplete(SETUP_JOBS, false);
    }

    private void uploadOutputDirectory(String directory, File quantSource) throws IOException
    {
        File sampleData = TestFileUtils.getSampleData(SAMPLE_DATA);
        WebDavUploadHelper webDav = new WebDavUploadHelper(PROJECT_NAME);
        webDav.mkDir(directory);
        for (String file : List.of("parameters.json", "sample_metadata.csv", "protein_groups.csv", "corrected_proteins.parquet"))
        {
            webDav.uploadFile(new File(sampleData, file), directory);
        }
        webDav.mkDir(directory + "/quant");
        uploadQuant(directory, quantSource);
    }

    private void uploadQuant(String directory, File quantSource)
    {
        WebDavUploadHelper webDav = new WebDavUploadHelper(PROJECT_NAME);
        for (File file : quantSource.listFiles())
        {
            webDav.uploadFile(file, directory + "/quant");
        }
    }

    private void importWithApi(String directory) throws IOException
    {
        SimplePostCommand command = new SimplePostCommand("skylineprism", "importApi");
        command.setParameters(Map.of("path", directory));
        try
        {
            command.execute(createDefaultConnection(), PROJECT_NAME);
        }
        catch (CommandException e)
        {
            throw new RuntimeException("The import API request failed", e);
        }
    }

    @Test
    public void testImportedResults() throws IOException, CommandException
    {
        goToProjectHome();
        assertTextPresent(DIRECTORY, TWO_GROUP_CONTRAST, TREND_CONTRAST);
        assertEquals("Samples imported from sample_metadata.csv", SAMPLE_COUNT, countRows("Sample", "AnalysisRunId/FilePath"));
        assertEquals("Results of both contrasts", 2 * FEATURE_COUNT, countRows("DifferentialResult", "ContrastId/AnalysisRunId/FilePath"));
        assertEquals("Per-sample values of the two-group contrast only, since a trend has none", FEATURE_COUNT * TWO_GROUP_SAMPLE_COUNT,
                countRows("SampleValue", "DifferentialResultId/ContrastId/AnalysisRunId/FilePath"));
        assertEquals("An abundance of each protein group in each sample, from corrected_proteins.parquet", FEATURE_COUNT * SAMPLE_COUNT,
                countRows("ProteinAbundance", "ProteinGroupId/AnalysisRunId/FilePath"));

        clickAndWait(Locator.linkWithText(DIRECTORY));
        assertTextPresent("Skyline-PRISM version", "26.33.0", "Processing Parameters");
        DataRegionTable contrasts = new DataRegionTable("Contrasts", this);
        assertEquals("Contrasts of the run", 2, contrasts.getDataRowCount());

        clickAndWait(Locator.linkWithText(TWO_GROUP_CONTRAST));
        assertTextPresent("adj.P < 0.05, |log2FC| >= 1", "positive log2FC is higher in Treated");
        waitForElement(VOLCANO_PLOT);
        assertTextPresent("Significant hits (0 of " + FEATURE_COUNT + " tested)", "No feature met adj.P < 0.05, |log2FC| >= 1.");
        clickAllResults();
        DataRegionTable results = new DataRegionTable("Results", this);
        assertEquals("Results of the two-group contrast", FEATURE_COUNT, results.getDataRowCount());

        String featureId = results.getDataAsText(0, "FeatureId");
        clickAndWait(results.link(0, "FeatureId"));
        waitForElement(ABUNDANCE_PLOT);
        assertTextPresent(featureId, "Per-sample values (table)",
                "No protein with this accession in the folder's Skyline documents");
        DataRegionTable featureResults = new DataRegionTable("FeatureResults", this);
        assertEquals("The feature should be in both contrasts of the run", 2, featureResults.getDataRowCount());

        clickAndWait(Locator.linkWithText(TREND_CONTRAST));
        waitForElement(VOLCANO_PLOT);
        assertTextPresent("log2 change across Week");
        clickAllResults();
        clickAndWait(new DataRegionTable("Results", this).link(0, "FeatureId"));
        waitForElement(TREND_PLOT);
        assertTextPresent("Abundance over Week");
        // Coloring the points by an annotation draws the plot again with a legend of the annotation's values.
        assertElementNotPresent(TREND_PLOT_LEGEND);
        selectOptionByText(TREND_COLOR_BY, "Condition");
        waitForElement(TREND_PLOT_LEGEND);
    }

    @Test
    public void testDeleteRun() throws IOException, CommandException
    {
        uploadOutputDirectory(DELETE_DIRECTORY, new File(TestFileUtils.getSampleData(SAMPLE_DATA), TWO_GROUP_QUANT));
        int runs = countRows("AnalysisRun");
        int values = countRows("SampleValue");
        importWithApi(DELETE_DIRECTORY);
        waitForPipelineJobsToComplete(SETUP_JOBS + 1, false);

        goToProjectHome();
        clickAndWait(Locator.linkWithText(DELETE_DIRECTORY));
        clickButton("Delete Run");
        assertTextPresent("Delete the analysis run " + DELETE_DIRECTORY + " and its 1 contrast?");
        clickButton("OK");
        assertEquals("The deleted run should be gone and the other run kept", runs, countRows("AnalysisRun"));
        assertEquals("The deleted run's per-sample values should be gone and the other run's kept", values, countRows("SampleValue"));
        assertElementNotPresent(Locator.linkWithText(DELETE_DIRECTORY));

        // The same run again, deleted with the Delete button of the grid in the web part.
        importWithApi(DELETE_DIRECTORY);
        goToModule("Pipeline");
        waitForPipelineJobsToComplete(SETUP_JOBS + 2, false);
        goToProjectHome();
        DataRegionTable runsGrid = new DataRegionTable(RUNS_GRID, this);
        assertEquals("Runs in the web part's grid", runs + 1, runsGrid.getDataRowCount());
        runsGrid.checkCheckbox(runsGrid.getRowIndexStrict("Name", DELETE_DIRECTORY));
        doAndWaitForPageToLoad(() ->
        {
            runsGrid.clickHeaderButton("Delete");
            assertAlertContains("Delete the selected analysis run and its contrasts?");
        });
        assertEquals("The run selected in the grid should be gone and the other run kept", runs, countRows("AnalysisRun"));
        assertEquals("The grid should be displayed again without the deleted run", runs, new DataRegionTable(RUNS_GRID, this).getDataRowCount());
        assertElementNotPresent(Locator.linkWithText(DELETE_DIRECTORY));
    }

    /**
     * Opens the page that the link of the contrast page leads to. A click on the link is intercepted in a headless
     * window, where the link is at the lower edge after the plot has been drawn.
     */
    private void clickAllResults()
    {
        beginAt(ALL_RESULTS_LINK.waitForElement(getDriver(), WAIT_FOR_JAVASCRIPT).getAttribute("href"));
    }

    private int countRows(String queryName) throws IOException, CommandException
    {
        return countRows(queryName, null);
    }

    /** @param filePathField the lookup to AnalysisRun.FilePath, to count only the rows of the run imported from DIRECTORY, or null for all */
    private int countRows(String queryName, String filePathField) throws IOException, CommandException
    {
        SelectRowsCommand command = new SelectRowsCommand("skylineprism", queryName);
        command.setMaxRows(1);
        if (filePathField != null)
        {
            command.addFilter(new Filter(filePathField, DIRECTORY));
        }
        return command.execute(createDefaultConnection(), PROJECT_NAME).getRowCount().intValue();
    }

    @Override
    protected String getProjectName()
    {
        return PROJECT_NAME;
    }

    @Override
    protected void doCleanup(boolean afterTest)
    {
        new APIContainerHelper(this).deleteProject(PROJECT_NAME, afterTest);
    }

    @Override
    public List<String> getAssociatedModules()
    {
        return List.of("skylineprism");
    }

    @Override
    protected BrowserType bestBrowser()
    {
        return BrowserType.CHROME;
    }
}
