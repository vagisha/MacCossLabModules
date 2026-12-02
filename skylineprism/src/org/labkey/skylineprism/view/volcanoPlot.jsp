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
<%@ page import="org.labkey.skylineprism.SkylinePrismController.VolcanoPlotBean" %>
<%@ page extends="org.labkey.api.jsp.JspBase" %>
<%!
    @Override
    public void addClientDependencies(ClientDependencies dependencies)
    {
        dependencies.add("vis/vis");
        dependencies.add("skylineprism/js/prismPlots.js");
    }
%>
<%
    JspView<VolcanoPlotBean> me = HttpView.currentView();
    VolcanoPlotBean bean = me.getModelBean();
    String elementId = "skylineprismVolcanoPlot";
    String messageId = "skylineprismVolcanoPlotMessage";
%>
<div id="<%=h(elementId)%>" role="img" aria-label="<%=h("Volcano plot of " + bean.contrastName() + ". The same results are in the Results grid below.")%>"></div>
<div id="<%=h(messageId)%>" role="status">Loading the volcano plot...</div>
<script type="text/javascript" nonce="<%=getScriptNonce()%>">
    LABKEY.Utils.onReady(function() {
        LABKEY.skylineprism.renderVolcanoPlot({
            renderTo: <%=q(elementId)%>,
            messageId: <%=q(messageId)%>,
            contrastId: <%=bean.contrastId()%>,
            title: <%=q(bean.contrastName())%>,
            xLabel: <%=q(bean.xLabel())%>,
            rule: <%=json(bean.rule(), 0)%>
        });
    });
</script>
