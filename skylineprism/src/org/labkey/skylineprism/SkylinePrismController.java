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
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.labkey.api.action.ApiResponse;
import org.labkey.api.action.ApiSimpleResponse;
import org.labkey.api.action.ApiUsageException;
import org.labkey.api.action.ConfirmAction;
import org.labkey.api.action.FormHandlerAction;
import org.labkey.api.action.MutatingApiAction;
import org.labkey.api.action.ReturnUrlForm;
import org.labkey.api.action.SimpleViewAction;
import org.labkey.api.action.SpringActionController;
import org.labkey.api.pipeline.PipeRoot;
import org.labkey.api.pipeline.PipelineService;
import org.labkey.api.pipeline.PipelineUrls;
import org.labkey.api.pipeline.PipelineValidationException;
import org.labkey.api.pipeline.browse.PipelinePathForm;
import org.labkey.api.data.CompareType;
import org.labkey.api.data.DataRegionSelection;
import org.labkey.api.data.SimpleFilter;
import org.labkey.api.data.Sort;
import org.labkey.api.data.TableInfo;
import org.labkey.api.data.TableSelector;
import org.labkey.api.query.FieldKey;
import org.labkey.api.query.QuerySettings;
import org.labkey.api.query.QueryView;
import org.labkey.api.security.RequiresPermission;
import org.labkey.api.security.permissions.DeletePermission;
import org.labkey.api.security.permissions.InsertPermission;
import org.labkey.api.security.permissions.ReadPermission;
import org.labkey.api.util.DOM.Renderable;
import org.labkey.api.util.DateUtil;
import org.labkey.api.util.PageFlowUtil;
import org.labkey.api.util.URLHelper;
import org.labkey.api.view.ActionURL;
import org.labkey.api.view.HtmlView;
import org.labkey.api.view.JspView;
import org.labkey.api.view.NavTree;
import org.labkey.api.view.NotFoundException;
import org.labkey.api.view.VBox;
import org.labkey.api.view.WebPartView;
import org.labkey.skylineprism.PrismParameterSummary.AnalysisInformation;
import org.labkey.skylineprism.PrismParameterSummary.QuantInformation;
import org.labkey.skylineprism.SkylinePrismManager.AbundancePoint;
import org.labkey.skylineprism.SkylinePrismManager.SamplePoint;
import org.labkey.skylineprism.SkylinePrismManager.SkylineProtein;
import org.labkey.skylineprism.importer.PrismImporter;
import org.labkey.skylineprism.importer.PrismOutputParser;
import org.labkey.skylineprism.model.PrismContrast;
import org.labkey.skylineprism.model.PrismResult;
import org.labkey.skylineprism.model.PrismRun;
import org.labkey.skylineprism.pipeline.PrismImportJob;
import org.labkey.skylineprism.view.PrismRunsWebPart;
import org.labkey.vfs.FileLike;
import org.springframework.validation.BindException;
import org.springframework.validation.Errors;
import org.springframework.web.servlet.ModelAndView;

import java.io.IOException;
import java.nio.file.Path;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.labkey.api.util.DOM.A;
import static org.labkey.api.util.DOM.Attribute.href;
import static org.labkey.api.util.DOM.Attribute.rel;
import static org.labkey.api.util.DOM.Attribute.scope;
import static org.labkey.api.util.DOM.Attribute.style;
import static org.labkey.api.util.DOM.Attribute.target;
import static org.labkey.api.util.DOM.DETAILS;
import static org.labkey.api.util.DOM.DIV;
import static org.labkey.api.util.DOM.H4;
import static org.labkey.api.util.DOM.LI;
import static org.labkey.api.util.DOM.P;
import static org.labkey.api.util.DOM.PRE;
import static org.labkey.api.util.DOM.SPAN;
import static org.labkey.api.util.DOM.SUMMARY;
import static org.labkey.api.util.DOM.TABLE;
import static org.labkey.api.util.DOM.TBODY;
import static org.labkey.api.util.DOM.TD;
import static org.labkey.api.util.DOM.TH;
import static org.labkey.api.util.DOM.THEAD;
import static org.labkey.api.util.DOM.TR;
import static org.labkey.api.util.DOM.UL;
import static org.labkey.api.util.DOM.at;
import static org.labkey.api.util.DOM.cl;

public class SkylinePrismController extends SpringActionController
{
    private static final DefaultActionResolver _actionResolver = new DefaultActionResolver(SkylinePrismController.class);

    private static final String PAGE_TITLE_RUNS = "Skyline-PRISM Analysis Runs";
    private static final String NOT_A_SUBDIRECTORY = "The Skyline-PRISM output directory must be a subdirectory of the folder's file root.";
    private static final String PAGE_TITLE_DELETE_RUN = "Delete Skyline-PRISM Analysis Run";
    private static final String TEXT_LINK_CLASS = "labkey-text-link";
    // A long line of preformatted text wraps at the width of the page, and a path with no spaces can break anywhere.
    private static final String WRAP_STYLE = "white-space: pre-wrap; overflow-wrap: anywhere";
    /** The format of the means in the results grids. */
    private static final String ABUNDANCE_FORMAT = "0.##";

    private static String formatAbundance(@Nullable Double value)
    {
        return value == null ? "" : new DecimalFormat(ABUNDANCE_FORMAT).format(value);
    }
    // An annotation with more values than this among the plotted samples is not offered as a color for the points.
    private static final int MAX_COLOR_GROUPS = 10;
    private static final String SAMPLE_TYPE_UNKNOWN = "unknown type";
    private static final String REGION_HITS = "Hits";
    private static final String REGION_RESULTS = "Results";
    private static final String REGION_ENRICHMENT_TERMS = "EnrichmentTerms";
    private static final int GRID_PAGE_SIZE = 20;
    // The URL parameter that sets the number of rows on a page of a grid is the name of the grid followed by this.
    private static final String PARAM_MAX_ROWS_SUFFIX = ".maxRows";
    // The summary of a details element, displayed in the link color after the element's own open and close arrow.
    private static final String DISCLOSURE_CLASS = "labkey-link";
    // LabKey's style sheet gives a summary "display: block", which removes the arrow. A list item has one.
    private static final String DISCLOSURE_STYLE = "display: list-item; font-weight: bold; margin: 12px 0";
    private static final String QC_REPORT_HTML = "qc_report.html";
    // Options of the prism differential command that set the thresholds of the hit rule.
    private static final String OPTION_ALPHA = "--alpha";
    private static final String OPTION_MIN_LOG2FC = "--min-log2fc";
    // With this flag the hit rule tests the p-value, not the adjusted p-value.
    private static final String FLAG_RAW_P = "--raw-p";
    // The value of "correction" in quant_parameters.json when no multiple-testing correction ran.
    private static final String CORRECTION_NONE = "none";
    // The value of "enrichment_direction" in quant_parameters.json when the hits were submitted as two lists.
    private static final String ENRICHMENT_SEPARATE = "separate";
    private static final String PARAM_ID = "id";
    private static final String FIELDS_TABLE_CLASS = "lk-fields-table";
    private static final String LABEL_CLASS = "labkey-form-label";
    private static final FieldKey FIELD_ANALYSIS_RUN_ID = FieldKey.fromParts("AnalysisRunId");
    private static final FieldKey FIELD_CONTRAST_ID = FieldKey.fromParts("ContrastId");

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
            PrismRunsWebPart view = new PrismRunsWebPart(getViewContext(), errors);
            view.setTitle(PAGE_TITLE_RUNS);
            return view;
        }

        @Override
        public void addNavTrail(NavTree root)
        {
            root.addChild(PAGE_TITLE_RUNS);
        }
    }

    public static class IdForm
    {
        private int _id;

        public int getId()
        {
            return _id;
        }

        public void setId(int id)
        {
            _id = id;
        }
    }

    /** One analysis run. Its information, processing parameters, contrasts and samples. */
    @RequiresPermission(ReadPermission.class)
    public class ShowRunAction extends SimpleViewAction<IdForm>
    {
        private PrismRun _run;

        @Override
        public ModelAndView getView(IdForm form, BindException errors)
        {
            _run = getRunOrThrow(form.getId());
            SkylinePrismSchema schema = new SkylinePrismSchema(getUser(), getContainer());

            List<Renderable> rows = new ArrayList<>();
            rows.add(property("Directory", _run.filePath()));
            rows.add(property("Skyline-PRISM version", _run.prismVersion()));
            rows.add(property("Processing date", formatDate(_run.processingDate())));
            rows.add(property("Host", _run.host()));
            AnalysisInformation information = PrismParameterSummary.analysisInformation(_run.parameters());
            rows.add(property("Source files", list(information.sourceFiles())));
            if (!information.isolationSchemes().isEmpty())
            {
                rows.add(property("Isolation scheme", list(information.isolationSchemes())));
            }
            rows.add(property("Publish id", _run.publishId()));
            rows.add(property("Samples", _run.sampleCount()));
            rows.add(property("Peptides", _run.peptideCount()));
            rows.add(property("Proteins", _run.proteinCount()));
            rows.add(property("Protein groups", _run.proteinGroupCount()));
            rows.add(property("Imported", formatDate(_run.created())));
            URLHelper qcReportUrl = getQcReportUrl(_run);
            if (qcReportUrl != null)
            {
                rows.add(TR(TH(at(scope, "row").cl(LABEL_CLASS), "QC report"),
                        TD(A(at(href, qcReportUrl, target, "_blank", rel, "noopener noreferrer"), QC_REPORT_HTML))));
            }

            VBox view = new VBox();
            List<Renderable> buttons = new ArrayList<>();
            if (getContainer().hasPermission(getUser(), DeletePermission.class))
            {
                buttons.add(PageFlowUtil.button("Delete Run").href(new ActionURL(DeleteRunAction.class, getContainer()).addParameter(PARAM_ID, _run.id())));
            }
            HtmlView runView = new HtmlView(DIV(TABLE(cl(FIELDS_TABLE_CLASS), rows), buttons.isEmpty() ? null : DIV(buttons)));
            runView.setTitle("Analysis Run");
            view.addView(runView);

            QueryView contrasts = filteredQueryView(schema, SkylinePrismSchema.TABLE_CONTRAST, "Contrasts", FIELD_ANALYSIS_RUN_ID, _run.id(), errors);
            contrasts.setTitle("Contrasts");
            view.addView(contrasts);

            HtmlView parametersView = new HtmlView(processingParameters(_run));
            parametersView.setTitle("Processing Parameters");
            view.addView(parametersView);

            QueryView samples = filteredQueryView(schema, SkylinePrismSchema.TABLE_SAMPLE, "Samples", FIELD_ANALYSIS_RUN_ID, _run.id(), errors);
            samples.setTitle("Samples");
            view.addView(samples);
            return view;
        }

        @Override
        public void addNavTrail(NavTree root)
        {
            root.addChild(PAGE_TITLE_RUNS, new ActionURL(BeginAction.class, getContainer()));
            root.addChild(_run != null ? _run.name() : "Analysis Run");
        }
    }

    /** One contrast. Its parameters, a volcano plot, its results and its enrichment terms. */
    @RequiresPermission(ReadPermission.class)
    public class ShowContrastAction extends SimpleViewAction<IdForm>
    {
        private PrismRun _run;
        private PrismContrast _contrast;

        @Override
        public ModelAndView getView(IdForm form, BindException errors)
        {
            _contrast = getContrastOrThrow(form.getId());
            _run = getRunOrThrow(_contrast.analysisRunId());
            SkylinePrismSchema schema = new SkylinePrismSchema(getUser(), getContainer());
            ContrastDesign design = ContrastDesign.parse(_contrast.parameters());

            HtmlView analysisView = new HtmlView(DIV(
                    TABLE(cl(FIELDS_TABLE_CLASS), analysisRows(_run, true)),
                    H4("Processing Parameters"),
                    processingParameters(_run)));
            analysisView.setTitle("Analysis Information");
            VBox view = new VBox(analysisView);

            QuantInformation quant = PrismParameterSummary.quantInformation(_contrast.headerLines());
            String command = _contrast.parameters() == null ? null : new JSONObject(_contrast.parameters()).optString("command", null);
            HtmlView quantView = new HtmlView(DIV(
                    TABLE(cl(FIELDS_TABLE_CLASS),
                            property("Contrast", _contrast.name()),
                            property("Level", _contrast.featureLevel()),
                            property("Method", quant.method() != null ? quant.method()
                                    : StringUtils.joinWith(", ", _contrast.testMethod(), _contrast.prior(), _contrast.design())),
                            property("Multiple testing", quant.multipleTesting() != null ? quant.multipleTesting() : _contrast.correction()),
                            property("Hit rule", _contrast.hitRule()),
                            property("Groups", quant.groups()),
                            property("Features tested", quant.featuresTested() != null ? quant.featuresTested() : _contrast.testedCount())),
                    StringUtils.isBlank(_contrast.headerLines()) ? null
                            : DETAILS(SUMMARY(cl(DISCLOSURE_CLASS).at(style, DISCLOSURE_STYLE), "Header lines of differential.csv"), PRE(_contrast.headerLines())),
                    DETAILS(SUMMARY(cl(DISCLOSURE_CLASS).at(style, DISCLOSURE_STYLE), "Quantification parameters (quant_parameters.json)"), PRE(prettyJson(_contrast.parameters()))),
                    StringUtils.isBlank(command) ? null : DIV(P("The command that Skyline-PRISM saved for this contrast"), PRE(at(style, WRAP_STYLE), command))));
            quantView.setTitle("Quantification Parameters");
            view.addView(quantView);

            Double alpha = PrismOutputParser.parseCommandOption(_contrast.parameters(), OPTION_ALPHA);
            Double minLog2Fc = PrismOutputParser.parseCommandOption(_contrast.parameters(), OPTION_MIN_LOG2FC);
            boolean rawP = PrismOutputParser.hasCommandFlag(_contrast.parameters(), FLAG_RAW_P);
            String higherIn = design.higherIn(_contrast.headerLines());
            TableInfo termTable = schema.getTableOrThrow(SkylinePrismSchema.TABLE_ENRICHMENT_TERM);
            boolean hasTerms = new TableSelector(termTable, new SimpleFilter(FIELD_CONTRAST_ID, _contrast.id()), null).exists();
            JspView<ContrastPlotsBean> plots = new JspView<>("/org/labkey/skylineprism/view/contrastPlots.jsp",
                    new ContrastPlotsBean(_contrast.id(), _contrast.name(), design.foldChangeLabel(), new JSONObject()
                            .put("alpha", alpha)
                            .put("minLog2Fc", minLog2Fc)
                            .put("rawP", rawP)
                            .put("corrected", !CORRECTION_NONE.equalsIgnoreCase(_contrast.correction())),
                            higherIn, enrichmentNote(_contrast.parameters(), higherIn), hasTerms, REGION_ENRICHMENT_TERMS));
            plots.setTitle("Differential abundance and functional enrichment");
            view.addView(plots);

            if (alpha != null && alpha > 0)
            {
                view.addView(hitsView(schema, alpha, minLog2Fc, rawP, errors));
            }
            else
            {
                // Without the thresholds of the hit rule there are no hits to list, so the grid has every result.
                QueryView results = filteredQueryView(schema, SkylinePrismSchema.TABLE_DIFFERENTIAL_RESULT, REGION_RESULTS, FIELD_CONTRAST_ID,
                        _contrast.id(), errors);
                results.setTitle("Results");
                view.addView(results);
            }

            List<String> termColumns = termTable.getDefaultVisibleColumns().stream()
                    .filter(column -> !column.equals(FIELD_CONTRAST_ID))
                    .map(FieldKey::toString)
                    .toList();
            JspView<EnrichmentTermsGridBean> terms = new JspView<>("/org/labkey/skylineprism/view/enrichmentTermsGrid.jsp",
                    new EnrichmentTermsGridBean(_contrast.id(), REGION_ENRICHMENT_TERMS, termColumns, GRID_PAGE_SIZE));
            terms.setTitle("Enrichment Terms");
            view.addView(terms);
            return view;
        }

        /**
         * The results of the contrast that are hits by Skyline-PRISM's rule, the most significant first. A result is a
         * hit when its p-value is below alpha and its absolute log2 fold change is at least minLog2Fc. The p-value is
         * the adjusted one unless rawP is true.
         */
        private WebPartView<?> hitsView(SkylinePrismSchema schema, double alpha, @Nullable Double minLog2Fc, boolean rawP, BindException errors)
        {
            FieldKey pValue = FieldKey.fromParts(rawP ? "PValue" : "AdjPValue");
            SimpleFilter hitFilter = new SimpleFilter(FIELD_CONTRAST_ID, _contrast.id());
            hitFilter.addCondition(pValue, alpha, CompareType.LT);
            if (minLog2Fc != null && minLog2Fc > 0)
            {
                hitFilter.addCondition(FieldKey.fromParts(SkylinePrismSchema.COL_ABS_LOG2FC), minLog2Fc, CompareType.GTE);
            }
            long hitCount = new TableSelector(schema.getTableOrThrow(SkylinePrismSchema.TABLE_DIFFERENTIAL_RESULT), hitFilter, null).getRowCount();
            ActionURL allResultsUrl = new ActionURL(ShowResultsAction.class, getContainer()).addParameter(PARAM_ID, _contrast.id());
            HtmlView allResults = new HtmlView(DIV(
                    hitCount > 0 ? null : P(StringUtils.isBlank(_contrast.hitRule()) ? "No feature is a hit." : "No feature met " + _contrast.hitRule() + "."),
                    P(A(cl(TEXT_LINK_CLASS).at(href, allResultsUrl),
                            _contrast.testedCount() == null ? "View all results" : "View all " + _contrast.testedCount() + " results"))));
            allResults.setFrame(WebPartView.FrameType.NONE);
            VBox view = new VBox(allResults);
            view.setFrame(WebPartView.FrameType.PORTAL);
            view.setTitle("Significant hits (" + hitCount + (_contrast.testedCount() == null ? "" : " of " + _contrast.testedCount() + " tested") + ")");
            if (hitCount > 0)
            {
                QuerySettings settings = schema.getSettings(getViewContext(), REGION_HITS, SkylinePrismSchema.TABLE_DIFFERENTIAL_RESULT);
                settings.getBaseFilter().addAllClauses(hitFilter);
                settings.setBaseSort(new Sort(pValue));
                setPageSize(settings, REGION_HITS);
                hideColumn(settings, schema, FIELD_CONTRAST_ID);
                QueryView hits = schema.createView(getViewContext(), settings, errors);
                hits.setShowDetailsColumn(false);
                hits.setFrame(WebPartView.FrameType.NONE);
                view.addView(hits);
            }
            return view;
        }

        @Override
        public void addNavTrail(NavTree root)
        {
            root.addChild(PAGE_TITLE_RUNS, new ActionURL(BeginAction.class, getContainer()));
            if (_run != null)
            {
                root.addChild(_run.name(), runUrl(_run.id()));
            }
            root.addChild(_contrast != null ? _contrast.name() : "Contrast");
        }
    }

    /** Every result of one contrast, as a grid. The contrast page lists only the hits and links here. */
    @RequiresPermission(ReadPermission.class)
    public class ShowResultsAction extends SimpleViewAction<IdForm>
    {
        private PrismRun _run;
        private PrismContrast _contrast;

        @Override
        public ModelAndView getView(IdForm form, BindException errors)
        {
            _contrast = getContrastOrThrow(form.getId());
            _run = getRunOrThrow(_contrast.analysisRunId());
            SkylinePrismSchema schema = new SkylinePrismSchema(getUser(), getContainer());
            QuerySettings settings = schema.getSettings(getViewContext(), REGION_RESULTS, SkylinePrismSchema.TABLE_DIFFERENTIAL_RESULT);
            settings.getBaseFilter().addCondition(FIELD_CONTRAST_ID, _contrast.id());
            hideColumn(settings, schema, FIELD_CONTRAST_ID);
            QueryView results = schema.createView(getViewContext(), settings, errors);
            results.setShowDetailsColumn(false);
            results.setTitle("All results of " + _contrast.name());
            return results;
        }

        @Override
        public void addNavTrail(NavTree root)
        {
            root.addChild(PAGE_TITLE_RUNS, new ActionURL(BeginAction.class, getContainer()));
            if (_run != null)
            {
                root.addChild(_run.name(), runUrl(_run.id()));
            }
            if (_contrast != null)
            {
                root.addChild(_contrast.name(), contrastUrl(_contrast.id()));
            }
            root.addChild("All Results");
        }
    }

    /**
     * One feature in one contrast. Its result, links to the matching proteins in the folder's Skyline documents, its
     * per-sample values grouped by the contrast's arms, and its results in the run's contrasts.
     */
    @RequiresPermission(ReadPermission.class)
    public class ShowFeatureAction extends SimpleViewAction<IdForm>
    {
        private PrismRun _run;
        private PrismContrast _contrast;
        private PrismResult _result;

        @Override
        public ModelAndView getView(IdForm form, BindException errors)
        {
            _result = SkylinePrismManager.getResult(getContainer(), form.getId());
            if (_result == null)
            {
                throw new NotFoundException("Could not find result " + form.getId() + " in this folder");
            }
            _contrast = getContrastOrThrow(_result.contrastId());
            _run = getRunOrThrow(_contrast.analysisRunId());
            SkylinePrismSchema schema = new SkylinePrismSchema(getUser(), getContainer());
            ContrastDesign design = ContrastDesign.parse(_contrast.parameters());

            List<String> accessions = _result.accession() == null ? List.of()
                    : Arrays.stream(StringUtils.splitByWholeSeparator(_result.accession(), SkylinePrismManager.ACCESSION_SEPARATOR)).toList();
            List<SkylineProtein> proteins = SkylinePrismManager.getSkylineProteins(getContainer(), _run.id(), accessions);
            Renderable proteinLinks = accessions.isEmpty() ? SPAN("The result has no accession")
                    : proteins.isEmpty() ? SPAN("No protein with this accession in the folder's Skyline documents")
                    : UL(proteins.stream().map(p -> LI(A(at(href, new ActionURL(SkylinePrismSchema.TARGETEDMS_CONTROLLER, SkylinePrismSchema.TARGETEDMS_PROTEIN_ACTION, getContainer())
                            .addParameter(PARAM_ID, p.peptideGroupId())), p.label()), " in " + p.fileName())));

            HtmlView featureView = new HtmlView(TABLE(cl(FIELDS_TABLE_CLASS),
                    property("Contrast", A(at(href, contrastUrl(_contrast.id())), _contrast.name())),
                    property("Analysis run", A(at(href, runUrl(_run.id())), _run.name())),
                    property("Feature id", _result.featureId()),
                    property("Label", _result.label()),
                    property("Gene", _result.gene()),
                    property("Protein", _result.protein()),
                    property("Accession", _result.accession()),
                    property("Skyline protein", proteinLinks),
                    property(design.foldChangeLabel(), _result.log2Fc()),
                    property("Fold change", _result.fc()),
                    property("Average expression", _result.aveExpr()),
                    property("Statistic", _result.statistic()),
                    property("P-value", _result.pValue()),
                    property("Adjusted p-value", _result.adjPValue()),
                    property("Mean A", _result.meanA()),
                    property("Mean B", _result.meanB())));
            featureView.setTitle(StringUtils.defaultIfBlank(_result.label(), _result.featureId()));
            VBox view = new VBox(featureView);

            List<SamplePoint> points = SkylinePrismManager.getSamplePoints(_result.id(), design.groupBy());
            WebPartView<?> trendView = points.isEmpty() && design.isTrend() ? trendView(design, featureView.getTitle()) : null;
            if (trendView != null)
            {
                view.addView(trendView);
            }
            else if (points.isEmpty())
            {
                HtmlView noValues = new HtmlView(DIV(design.isTrend()
                        ? "Skyline-PRISM writes no per-sample values for a trend contrast."
                        : "This contrast has no per-sample values. Skyline-PRISM writes them to differential_values.csv."));
                noValues.setTitle("Per-Sample Values");
                view.addView(noValues);
            }
            else
            {
                JSONArray json = new JSONArray();
                // A sample in neither arm gets an arm of its own, so the plot and the table below show the same samples.
                Set<String> arms = new LinkedHashSet<>(design.arms());
                points.forEach(p -> {
                    String arm = design.armOf(p.groupValue());
                    arms.add(arm);
                    json.put(new JSONObject().put("arm", arm).put("sample", p.replicateName()).put("value", p.value()));
                });
                JspView<AbundancePlotBean> plot = new JspView<>("/org/labkey/skylineprism/view/abundancePlot.jsp",
                        new AbundancePlotBean(featureView.getTitle(), _contrast.name(), json, List.copyOf(arms), design.groupBy()));
                HtmlView table = new HtmlView(DETAILS(SUMMARY(cl(DISCLOSURE_CLASS).at(style, DISCLOSURE_STYLE), "Per-sample values (table)"),
                        TABLE(cl("labkey-data-region-legacy", "labkey-show-borders"),
                                THEAD(TR(TH(at(scope, "col"), "Sample"), TH(at(scope, "col"), StringUtils.defaultString(design.groupBy(), "Arm")),
                                        TH(at(scope, "col"), "Abundance"))),
                                TBODY(points.stream().map(p -> TR(TD(p.replicateName()), TD(design.armOf(p.groupValue())),
                                        TD(formatAbundance(p.value()))))))));
                VBox plotAndTable = new VBox(plot, table);
                plotAndTable.setTitle("Per-Sample Values");
                plotAndTable.setFrame(WebPartView.FrameType.PORTAL);
                view.addView(plotAndTable);
            }

            QueryView otherContrasts = filteredQueryView(schema, SkylinePrismSchema.TABLE_DIFFERENTIAL_RESULT, "FeatureResults",
                    FieldKey.fromParts(FIELD_CONTRAST_ID.getName(), FIELD_ANALYSIS_RUN_ID.getName()), _run.id(), errors);
            otherContrasts.getSettings().getBaseFilter().addCondition(FieldKey.fromParts("FeatureId"), _result.featureId());
            otherContrasts.setTitle("This Feature in the Run's Contrasts");
            view.addView(otherContrasts);
            return view;
        }

        /**
         * The abundance of the feature in each sample against the sample's value of the trend column. The abundances
         * are the run's, from corrected_proteins.parquet, since Skyline-PRISM writes no per-sample values for a trend.
         * A sample is plotted when its value of the trend column is a number.
         * @return the plot and a table of the same values, or null if no abundance of the feature can be plotted
         */
        private @Nullable WebPartView<?> trendView(ContrastDesign design, String featureName)
        {
            String trendOver = Objects.requireNonNull(design.trendOver());
            List<AbundancePoint> abundances = SkylinePrismManager.getAbundancePoints(_run.id(), _result.featureId(), trendOver, design.restrictTo());
            Map<Integer, Map<String, String>> annotations = SkylinePrismManager.getSampleAnnotations(_run.id());
            JSONArray json = new JSONArray();
            List<Renderable> rows = new ArrayList<>();
            // The samples that are not plotted, counted by sample type.
            Map<String, Integer> withoutNumber = new TreeMap<>();
            // For each annotation, the values that the plotted samples have.
            Map<String, Set<String>> annotationValues = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (AbundancePoint p : abundances)
            {
                Double x = PrismOutputParser.parseDouble(StringUtils.trimToNull(p.groupValue()));
                if (x == null || x.isInfinite() || p.value() == null)
                {
                    withoutNumber.merge(StringUtils.defaultIfBlank(p.sampleType(), SAMPLE_TYPE_UNKNOWN), 1, Integer::sum);
                    continue;
                }
                Map<String, String> sampleAnnotations = annotations.getOrDefault(p.sampleId(), Map.of());
                sampleAnnotations.forEach((name, value) ->
                        annotationValues.computeIfAbsent(name, n -> new LinkedHashSet<>()).add(StringUtils.defaultString(value)));
                json.put(new JSONObject().put("x", x).put("sample", p.replicateName()).put("value", p.value())
                        .put("annotations", new JSONObject(sampleAnnotations)));
                rows.add(TR(TD(p.replicateName()), TD(p.groupValue()), TD(formatAbundance(p.value()))));
            }
            if (json.isEmpty())
            {
                return null;
            }
            // An annotation can color the points when it separates them into a few groups. The trend column is the x-axis.
            JSONArray colorColumns = new JSONArray();
            annotationValues.forEach((name, values) -> {
                if (!name.equalsIgnoreCase(trendOver) && values.size() > 1 && values.size() <= MAX_COLOR_GROUPS)
                {
                    colorColumns.put(name);
                }
            });
            JspView<TrendPlotBean> plot = new JspView<>("/org/labkey/skylineprism/view/trendPlot.jsp",
                    new TrendPlotBean(featureName, _contrast.name(), json, trendOver, new JSONObject(withoutNumber), colorColumns));
            HtmlView table = new HtmlView(DETAILS(SUMMARY(cl(DISCLOSURE_CLASS).at(style, DISCLOSURE_STYLE), "Per-sample values (table)"),
                    TABLE(cl("labkey-data-region-legacy", "labkey-show-borders"),
                            THEAD(TR(TH(at(scope, "col"), "Sample"), TH(at(scope, "col"), trendOver), TH(at(scope, "col"), "Abundance"))),
                            TBODY(rows))));
            VBox plotAndTable = new VBox(plot, table);
            plotAndTable.setTitle("Abundance over " + trendOver);
            plotAndTable.setFrame(WebPartView.FrameType.PORTAL);
            return plotAndTable;
        }

        @Override
        public void addNavTrail(NavTree root)
        {
            root.addChild(PAGE_TITLE_RUNS, new ActionURL(BeginAction.class, getContainer()));
            if (_run != null)
            {
                root.addChild(_run.name(), runUrl(_run.id()));
            }
            if (_contrast != null)
            {
                root.addChild(_contrast.name(), contrastUrl(_contrast.id()));
            }
            root.addChild(_result != null ? StringUtils.defaultIfBlank(_result.label(), _result.featureId()) : "Feature");
        }
    }

    /** The id of one analysis run, or the runs selected in a grid when there is no id. */
    public static class DeleteRunsForm extends ReturnUrlForm
    {
        private Integer _id;

        public Integer getId()
        {
            return _id;
        }

        public void setId(Integer id)
        {
            _id = id;
        }
    }

    /**
     * Deletes one analysis run, or the runs selected in a grid, and every row that belongs to them. The files in the
     * file root are not touched.
     */
    @RequiresPermission(DeletePermission.class)
    public class DeleteRunAction extends ConfirmAction<DeleteRunsForm>
    {
        private final List<PrismRun> _runs = new ArrayList<>();

        @Override
        public void validateCommand(DeleteRunsForm form, Errors errors)
        {
            if (form.getId() != null)
            {
                _runs.add(getRunOrThrow(form.getId()));
            }
            else
            {
                DataRegionSelection.getSelectedIntegers(getViewContext(), false).forEach(id -> _runs.add(getRunOrThrow(id.intValue())));
            }
            if (_runs.isEmpty())
            {
                errors.reject(ERROR_MSG, "No analysis run was selected.");
            }
        }

        @Override
        public ModelAndView getFailView(DeleteRunsForm form, BindException errors)
        {
            setTitle(PAGE_TITLE_DELETE_RUN);
            return super.getFailView(form, errors);
        }

        @Override
        public ModelAndView getConfirmView(DeleteRunsForm form, BindException errors)
        {
            setTitle(PAGE_TITLE_DELETE_RUN);
            String filesNote = "The files in the file root are not deleted. A run can be imported again from them.";
            if (_runs.size() == 1)
            {
                PrismRun run = _runs.get(0);
                int contrastCount = SkylinePrismManager.getContrasts(run.id()).size();
                return new HtmlView(DIV(
                        P("Delete the analysis run " + run.name() + " and its " + contrastCount + (contrastCount == 1 ? " contrast?" : " contrasts?")),
                        P(filesNote)));
            }
            return new HtmlView(DIV(
                    P("Delete these " + _runs.size() + " analysis runs and their contrasts?"),
                    UL(_runs.stream().map(run -> LI(run.name()))),
                    P(filesNote)));
        }

        @Override
        public boolean handlePost(DeleteRunsForm form, BindException errors)
        {
            _runs.forEach(run -> SkylinePrismManager.deleteRun(getContainer(), run.id()));
            DataRegionSelection.clearAll(getViewContext(), null);
            return true;
        }

        @Override
        public URLHelper getSuccessURL(DeleteRunsForm form)
        {
            return form.getReturnActionURL(new ActionURL(BeginAction.class, getContainer()));
        }
    }

    /**
     * The bean of contrastPlots.jsp.
     * rule is Skyline-PRISM's hit rule, read from the saved command. alpha and minLog2Fc are its thresholds, and either
     * one is absent when the command does not give a number for it. rawP is true when the rule tests the p-value and not
     * the adjusted p-value. corrected is true when a multiple-testing correction ran.
     * higherIn is what a positive change is higher in, or null if that is not known.
     * enrichmentNote says how the enrichment was run, or is null when quant_parameters.json does not say that it was run.
     * termsRegionName is the data region of the Enrichment Terms grid, which a selected term filters.
     */
    public record ContrastPlotsBean(int contrastId, String contrastName, String xLabel, JSONObject rule, @Nullable String higherIn,
                                    @Nullable String enrichmentNote, boolean hasEnrichmentTerms, String termsRegionName) {}

    /** The bean of enrichmentTermsGrid.jsp. columns are the names of the columns to display. */
    public record EnrichmentTermsGridBean(int contrastId, String regionName, List<String> columns, int maxRows) {}

    /**
     * How Skyline-PRISM ran the enrichment, from quant_parameters.json. The organism, the sources and whether the hits
     * were submitted as one list or as two.
     * @return the text, or null if the file does not say that enrichment was enabled
     */
    static @Nullable String enrichmentNote(@Nullable String json, @Nullable String higherIn)
    {
        JSONObject parameters = json == null ? null : new JSONObject(json);
        if (parameters == null || !parameters.optBoolean("enrichment_enabled", false))
        {
            return null;
        }
        StringBuilder note = new StringBuilder();
        String organism = parameters.optString("enrichment_organism", null);
        note.append(StringUtils.isBlank(organism) ? "The g:Profiler organism was not recorded." : "g:Profiler organism " + organism + ".");
        List<String> sources = ContrastDesign.strings(parameters.optJSONArray("enrichment_sources"));
        if (!sources.isEmpty())
        {
            note.append(" Sources ").append(String.join(", ", sources)).append(".");
        }
        if (ENRICHMENT_SEPARATE.equalsIgnoreCase(parameters.optString("enrichment_direction", null)))
        {
            note.append(" Hits with a positive and a negative change").append(higherIn == null ? "" : ", higher and lower in " + higherIn + ",")
                    .append(" were submitted as two lists, so each term says which way its genes moved.");
        }
        else
        {
            note.append(" Every hit was submitted as one list, whichever way it moved.");
        }
        return note.toString();
    }

    /**
     * The bean of trendPlot.jsp. Each point has x, the sample's value of the trend column, the sample and the abundance.
     * samplesWithoutNumber has, for each sample type, the number of samples that are not plotted because their value of
     * the column is not a number. colorColumns are the annotations that can color the points.
     */
    public record TrendPlotBean(String featureName, String contrastName, JSONArray points, String trendOver, JSONObject samplesWithoutNumber,
                                JSONArray colorColumns) {}

    /** The bean of abundancePlot.jsp. Each point has the arm, the sample and the value. */
    public record AbundancePlotBean(String featureName, String contrastName, JSONArray points, List<String> arms, String xLabel) {}

    /**
     * The design of a contrast from quant_parameters.json. Each arm is one or more values of the group_by annotation.
     * The arms group the per-sample values and label the fold change.
     */
    record ContrastDesign(@Nullable String groupBy, @NotNull List<String> groupA, @NotNull List<String> groupB, @Nullable String trendOver,
                          @NotNull Map<String, List<String>> restrictTo)
    {
        // The header line of a trend, for example "# trend: Week from 0 to 8 (span 8); ...". Group 1 is the largest value.
        private static final Pattern TREND_RANGE = Pattern.compile("(?m)^# trend: .+ from \\S+ to (\\S+)");

        static ContrastDesign parse(@Nullable String json)
        {
            JSONObject contrast = json == null ? null : new JSONObject(json).optJSONObject("contrast");
            if (contrast == null)
            {
                return new ContrastDesign(null, List.of(), List.of(), null, Map.of());
            }
            // A trend can be fitted on only the samples that have one of the listed values of an annotation.
            Map<String, List<String>> restrictTo = new LinkedHashMap<>();
            JSONArray restrictions = contrast.optJSONArray("restrict_to");
            for (int i = 0; restrictions != null && i < restrictions.length(); i++)
            {
                JSONObject restriction = restrictions.optJSONObject(i);
                String column = restriction == null ? null : restriction.optString("column", null);
                if (column != null)
                {
                    restrictTo.put(column, strings(restriction.optJSONArray("values")));
                }
            }
            return new ContrastDesign(contrast.optString("group_by", null), strings(contrast.optJSONArray("group_a")),
                    strings(contrast.optJSONArray("group_b")), contrast.optString("trend_over", null), restrictTo);
        }

        static List<String> strings(@Nullable JSONArray array)
        {
            List<String> values = new ArrayList<>();
            for (int i = 0; array != null && i < array.length(); i++)
            {
                values.add(array.optString(i, ""));
            }
            return values;
        }

        boolean isTrend()
        {
            return trendOver != null;
        }

        String foldChangeLabel()
        {
            if (isTrend())
            {
                return "log2 change across " + trendOver;
            }
            return groupA.isEmpty() ? "log2 fold change" : "log2 fold change, " + String.join(" + ", groupB) + " vs " + String.join(" + ", groupA);
        }

        /**
         * What a positive change is higher in, as Skyline-PRISM names it in the quant report. Arm B of a two-arm
         * contrast. For a trend, the largest value of the trend column.
         * @param headerLines the lines that start with # in differential.csv. The one for a trend gives the column's range
         * @return the name, or null if the design or the header lines do not give one
         */
        @Nullable String higherIn(@Nullable String headerLines)
        {
            if (isTrend())
            {
                Matcher matcher = headerLines == null ? null : TREND_RANGE.matcher(headerLines);
                return matcher != null && matcher.find() ? matcher.group(1) : null;
            }
            return groupB.isEmpty() ? null : String.join(" + ", groupB);
        }

        /** Arm A first. */
        List<String> arms()
        {
            return List.of(String.join(" + ", groupA), String.join(" + ", groupB));
        }

        /** The arm of a sample with this value of group_by, or a label of its own for a sample in neither arm. */
        String armOf(@Nullable String groupValue)
        {
            if (groupValue == null)
            {
                return groupBy == null ? "Not in an arm" : "No " + groupBy;
            }
            if (groupA.contains(groupValue))
            {
                return arms().get(0);
            }
            if (groupB.contains(groupValue))
            {
                return arms().get(1);
            }
            return groupValue;
        }
    }

    private PrismRun getRunOrThrow(int runId)
    {
        PrismRun run = SkylinePrismManager.getRun(getContainer(), runId);
        if (run == null)
        {
            throw new NotFoundException("Could not find analysis run " + runId + " in this folder");
        }
        return run;
    }

    private PrismContrast getContrastOrThrow(int contrastId)
    {
        PrismContrast contrast = SkylinePrismManager.getContrast(getContainer(), contrastId);
        if (contrast == null)
        {
            throw new NotFoundException("Could not find contrast " + contrastId + " in this folder");
        }
        return contrast;
    }

    private ActionURL runUrl(int runId)
    {
        return new ActionURL(ShowRunAction.class, getContainer()).addParameter(PARAM_ID, runId);
    }

    private ActionURL contrastUrl(int contrastId)
    {
        return new ActionURL(ShowContrastAction.class, getContainer()).addParameter(PARAM_ID, contrastId);
    }

    /** A grid of a skylineprism table, filtered to the rows whose filterField has the value. */
    private QueryView filteredQueryView(SkylinePrismSchema schema, String queryName, String dataRegionName, FieldKey filterField, Object value,
                                        BindException errors)
    {
        QuerySettings settings = schema.getSettings(getViewContext(), dataRegionName, queryName);
        settings.getBaseFilter().addCondition(filterField, value);
        setPageSize(settings, dataRegionName);
        hideColumn(settings, schema, filterField);
        QueryView view = schema.createView(getViewContext(), settings, errors);
        view.setShowDetailsColumn(false);
        return view;
    }

    /** Leaves a column out of the grid's default columns. A column that the grid is filtered on has one value in every row. */
    private void hideColumn(QuerySettings settings, SkylinePrismSchema schema, FieldKey column)
    {
        List<FieldKey> columns = new ArrayList<>(schema.getTableOrThrow(settings.getQueryName()).getDefaultVisibleColumns());
        if (columns.remove(column))
        {
            settings.setFieldKeys(columns);
        }
    }

    /** Sets the number of rows on a page of a grid that shares its page with other content, unless the URL sets one. */
    private void setPageSize(QuerySettings settings, String dataRegionName)
    {
        if (getViewContext().getActionURL().getParameter(dataRegionName + PARAM_MAX_ROWS_SUFFIX) == null)
        {
            settings.setMaxRows(GRID_PAGE_SIZE);
        }
    }

    /** @return the URL of qc_report.html in the run's directory, or null if there is no such file */
    private @Nullable URLHelper getQcReportUrl(PrismRun run)
    {
        PipeRoot root = PipelineService.get().findPipelineRoot(getContainer());
        if (root == null)
        {
            return null;
        }
        FileLike report = root.resolvePathToFileLike(run.filePath() + "/" + QC_REPORT_HTML);
        if (report == null || !report.isFile())
        {
            return null;
        }
        return new URLHelper(true).setPath(root.getWebdavURL().getPath() + run.filePath() + "/" + QC_REPORT_HTML);
    }

    /** The rows of the Analysis Information table of a Skyline-PRISM report, from the run's parameters.json. */
    private List<Renderable> analysisRows(PrismRun run, boolean linkToRun)
    {
        AnalysisInformation information = PrismParameterSummary.analysisInformation(run.parameters());
        List<Renderable> rows = new ArrayList<>();
        if (linkToRun)
        {
            rows.add(property("Analysis run", A(at(href, runUrl(run.id())), run.name())));
        }
        rows.add(property("Pipeline", information.pipeline()));
        rows.add(property("Processing date", information.processingDate()));
        rows.add(property("Computer", information.computer()));
        rows.add(property("Source files", list(information.sourceFiles())));
        if (!information.isolationSchemes().isEmpty())
        {
            rows.add(property("Isolation scheme", list(information.isolationSchemes())));
        }
        return rows;
    }

    /** The Processing Parameters table of a Skyline-PRISM report, and the whole of parameters.json in a section that opens. */
    private static Renderable processingParameters(PrismRun run)
    {
        List<Renderable> rows = new ArrayList<>();
        PrismParameterSummary.processingParameters(run.parameters()).forEach((stage, settings) -> rows.add(property(stage, settings)));
        return DIV(
                rows.isEmpty() ? null : TABLE(cl(FIELDS_TABLE_CLASS), rows),
                DETAILS(SUMMARY(cl(DISCLOSURE_CLASS).at(style, DISCLOSURE_STYLE), "Full configuration (" + PrismImporter.PARAMETERS_JSON + ")"),
                        PRE(prettyJson(run.parameters()))));
    }

    /** One value as text, several as a list, and none as "not recorded". */
    private static Object list(List<String> values)
    {
        if (values.isEmpty())
        {
            return "not recorded";
        }
        return values.size() == 1 ? values.getFirst() : UL(values.stream().map(value -> LI(value)));
    }

    private static Renderable property(String label, @Nullable Object value)
    {
        return TR(TH(at(scope, "row").cl(LABEL_CLASS), label), TD(value instanceof Renderable r ? r : value == null ? "" : String.valueOf(value)));
    }

    private static String formatDate(@Nullable Date date)
    {
        return date == null ? "" : DateUtil.formatDateTime(date, "yyyy-MM-dd HH:mm");
    }

    private static String prettyJson(@Nullable String json)
    {
        if (json == null)
        {
            return "";
        }
        try
        {
            return new JSONObject(json).toString(2);
        }
        catch (JSONException e)
        {
            return json;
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
        String path = realRelativePath(root, directory);
        if (path == null)
        {
            path = root.relativePath(directory);
            path = path == null ? null : StringUtils.strip(path.replace('\\', '/'), "/");
        }
        if (StringUtils.isEmpty(path) || ".".equals(path))
        {
            throw new PipelineValidationException(NOT_A_SUBDIRECTORY);
        }
        PrismImportJob job = new PrismImportJob(getViewBackgroundInfo(), root, path);
        PipelineService.get().queueJob(job);
        return job;
    }

    /**
     * @return the directory's path relative to the file root with the case of the names on disk, so "prism-output" and
     * "PRISM-Output" on Windows are one AnalysisRun. Null when the real path is not under the real root, as through a
     * junction, or when the file root is not on a local disk.
     */
    private static @Nullable String realRelativePath(PipeRoot root, FileLike directory)
    {
        try
        {
            Path rootPath = root.getRootNioPath().toRealPath();
            Path directoryPath = directory.toNioPathForRead().toRealPath();
            return directoryPath.startsWith(rootPath) ? rootPath.relativize(directoryPath).toString().replace('\\', '/') : null;
        }
        catch (IOException | UnsupportedOperationException e)
        {
            return null;
        }
    }
}
