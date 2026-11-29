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
<%@ page import="org.json.JSONArray" %>
<%@ page import="org.labkey.api.view.HttpView" %>
<%@ page import="org.labkey.api.view.JspView" %>
<%@ page import="org.labkey.api.view.template.ClientDependencies" %>
<%@ page import="org.labkey.skylineprism.SkylinePrismController.AbundancePlotBean" %>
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
    JspView<AbundancePlotBean> me = HttpView.currentView();
    AbundancePlotBean bean = me.getModelBean();
    String elementId = "skylineprismAbundancePlot";
    String messageId = "skylineprismAbundancePlotMessage";
%>
<div id="<%=h(elementId)%>" role="img" aria-label="<%=h("Per-sample abundances of " + bean.featureName() + " in " + bean.contrastName() + ". The values are in the table below.")%>"></div>
<div id="<%=h(messageId)%>" role="status"></div>
<script type="text/javascript" nonce="<%=getScriptNonce()%>">
    LABKEY.Utils.onReady(function() {
        LABKEY.skylineprism.renderAbundancePlot({
            renderTo: <%=q(elementId)%>,
            messageId: <%=q(messageId)%>,
            points: <%=json(bean.points(), 0)%>,
            arms: <%=json(new JSONArray(bean.arms()), 0)%>,
            xLabel: <%=q(bean.xLabel())%>
        });
    });
</script>
