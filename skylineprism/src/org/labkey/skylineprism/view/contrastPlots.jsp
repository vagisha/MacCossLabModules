<%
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
%>
<%@ page import="org.labkey.api.view.HttpView" %>
<%@ page import="org.labkey.api.view.JspView" %>
<%@ page import="org.labkey.api.view.template.ClientDependencies" %>
<%@ page import="org.labkey.skylineprism.SkylinePrismController.ContrastPlotsBean" %>
<%@ page extends="org.labkey.api.jsp.JspBase" %>
<%!
    @Override
    public void addClientDependencies(ClientDependencies dependencies)
    {
        dependencies.add("vis/vis");
        dependencies.add("skylineprism/js/prismPlots.js");
        dependencies.add("skylineprism/css/prismPlots.css");
    }
%>
<%
    JspView<ContrastPlotsBean> me = HttpView.currentView();
    ContrastPlotsBean bean = me.getModelBean();
    String volcanoId = "skylineprismVolcanoPlot";
    String volcanoMessageId = "skylineprismVolcanoPlotMessage";
    String markMessageId = "skylineprismVolcanoPlotMarks";
    String enrichmentId = "skylineprismEnrichmentPlots";
    String enrichmentMessageId = "skylineprismEnrichmentPlotsMessage";
%>
<div class="skylineprism-contrast-plots">
    <div class="skylineprism-contrast-plots-columns<%=h(bean.hasEnrichmentTerms() ? " skylineprism-two-columns" : "")%>">
        <div class="skylineprism-contrast-plots-column skylineprism-volcano-column">
            <div id="<%=h(volcanoId)%>" role="img" aria-label="<%=h("Volcano plot of " + bean.contrastName() + ". The same results are in the Results grid below.")%>"></div>
            <div id="<%=h(volcanoMessageId)%>" role="status">Loading the volcano plot...</div>
            <div id="<%=h(markMessageId)%>" role="status"></div>
        </div>
        <div class="skylineprism-contrast-plots-column">
            <% if (bean.enrichmentNote() != null) { %>
            <p><%=h(bean.enrichmentNote())%></p>
            <% } %>
            <% if (bean.hasEnrichmentTerms()) { %>
            <p>Select a term to highlight its proteins on the volcano plot and to filter the Enrichment Terms grid to the term.</p>
            <div id="<%=h(enrichmentId)%>"></div>
            <div id="<%=h(enrichmentMessageId)%>" role="status">Loading the enrichment terms...</div>
            <% } else { %>
            <p>No enrichment terms were imported for this contrast.</p>
            <% } %>
        </div>
    </div>
</div>
<script type="text/javascript" nonce="<%=getScriptNonce()%>">
    LABKEY.Utils.onReady(function() {
        LABKEY.skylineprism.renderContrastPlots({
            markMessageId: <%=q(markMessageId)%>,
            termsRegionName: <%=q(bean.termsRegionName())%>,
            volcano: {
                renderTo: <%=q(volcanoId)%>,
                messageId: <%=q(volcanoMessageId)%>,
                contrastId: <%=bean.contrastId()%>,
                title: <%=q(bean.contrastName())%>,
                xLabel: <%=q(bean.xLabel())%>,
                rule: <%=json(bean.rule(), 0)%>
            },
            enrichment: !<%=bean.hasEnrichmentTerms()%> ? null : {
                renderTo: <%=q(enrichmentId)%>,
                messageId: <%=q(enrichmentMessageId)%>,
                contrastId: <%=bean.contrastId()%>,
                contrastName: <%=q(bean.contrastName())%>,
                higherIn: <%=q(bean.higherIn())%>
            }
        });
    });
</script>
