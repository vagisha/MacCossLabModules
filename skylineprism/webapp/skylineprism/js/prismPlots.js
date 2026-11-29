/*
 * Copyright (c) 2026 LabKey Corporation
 *
 * Licensed under the Apache License, Version 2.0: http://www.apache.org/licenses/LICENSE-2.0
 */
/**
 * Plots of the results that Skyline-PRISM computed. The values are the imported values. The display changes are the
 * -log10 of the adjusted p-value on the volcano plot's y-axis, the log scale of the abundance plot's y-axis, 4-digit
 * rounding in the hover text, and leaving out points that a log axis cannot place.
 */
if (!LABKEY.skylineprism) {
    LABKEY.skylineprism = {};
}

(function() {

    const PLOT_HEIGHT = 500;
    const MIN_WIDTH = 500;

    function plotWidth(renderTo) {
        const el = document.getElementById(renderTo);
        return Math.max(MIN_WIDTH, Math.min(1000, (el && el.parentElement ? el.parentElement.clientWidth : 800) - 20));
    }

    /** Writes a message to the status element next to the plot. A message that replaces the plot also removes the plot's role. */
    function showMessage(config, message, replacesPlot) {
        document.getElementById(config.messageId).textContent = message;
        if (replacesPlot) {
            document.getElementById(config.renderTo).removeAttribute('role');
            document.getElementById(config.renderTo).removeAttribute('aria-label');
        }
    }

    function featureUrl(resultId) {
        return LABKEY.ActionURL.buildURL('skylineprism', 'showFeature', null, {id: resultId});
    }

    function formatNumber(value) {
        if (value === null || value === undefined) {
            return '';
        }
        return Math.abs(value) < 0.001 && value !== 0 ? value.toExponential(3) : value.toPrecision(4);
    }

    /**
     * A volcano plot of one contrast. log2 fold change on the x-axis, -log10 of the adjusted p-value on the y-axis.
     * Points are not colored by significance. A click on a point opens the feature page.
     * config.renderTo - the id of the element to draw into
     * config.messageId - the id of the status element for messages
     * config.contrastId - the Id of the Contrast row
     * config.xLabel - the x-axis label
     */
    LABKEY.skylineprism.renderVolcanoPlot = function(config) {
        LABKEY.Query.selectRows({
            schemaName: 'skylineprism',
            queryName: 'DifferentialResult',
            columns: 'Id,FeatureId,Label,Gene,Log2Fc,AdjPValue',
            filterArray: [LABKEY.Filter.create('ContrastId', config.contrastId)],
            maxRows: -1,
            requiredVersion: 9.1,
            success: function(response) {
                showMessage(config, '', false);
                const points = [];
                let skipped = 0;
                response.rows.forEach(function(row) {
                    const log2Fc = row.Log2Fc.value;
                    const adjP = row.AdjPValue.value;
                    if (log2Fc === null || adjP === null || adjP <= 0) {
                        skipped++;
                        return;
                    }
                    points.push({
                        id: row.Id.value,
                        name: row.Label.value || row.Gene.value || row.FeatureId.value,
                        log2Fc: log2Fc,
                        adjP: adjP,
                        y: -Math.log10(adjP)
                    });
                });
                if (points.length === 0) {
                    showMessage(config, 'No result of this contrast has both a log2 fold change and an adjusted p-value above 0.', true);
                    return;
                }
                const plot = new LABKEY.vis.Plot({
                    renderTo: config.renderTo,
                    rendererType: 'd3',
                    width: plotWidth(config.renderTo),
                    height: PLOT_HEIGHT,
                    labels: {
                        x: {value: config.xLabel || 'log2 fold change'},
                        y: {value: '-log10 adjusted p-value'}
                    },
                    layers: [new LABKEY.vis.Layer({
                        data: points,
                        geom: new LABKEY.vis.Geom.Point({size: 3, opacity: 0.85, color: '#3366cc'}),
                        aes: {
                            x: 'log2Fc',
                            y: 'y',
                            hoverText: function(row) {
                                return row.name + '\nlog2 fold change: ' + formatNumber(row.log2Fc)
                                        + '\nadjusted p-value: ' + formatNumber(row.adjP);
                            },
                            pointClickFn: function(event, row) {
                                window.location = featureUrl(row.id);
                            }
                        }
                    })],
                    scales: {
                        x: {scaleType: 'continuous'},
                        y: {scaleType: 'continuous'}
                    }
                });
                plot.render();
                if (skipped > 0) {
                    showMessage(config, skipped + (skipped === 1 ? ' result is' : ' results are') + ' not plotted. A point needs a log2 fold change and an adjusted p-value above 0.', false);
                }
            },
            failure: function(error) {
                showMessage(config, 'The results could not be loaded. ' + (error && error.exception ? error.exception : ''), true);
            }
        });
    };

    /**
     * The per-sample abundances of one feature in one contrast, one column of points per arm.
     * config.renderTo - the id of the element to draw into
     * config.messageId - the id of the status element for messages
     * config.points - [{arm, sample, value}], value on the linear scale
     * config.arms - the arm labels in display order
     */
    LABKEY.skylineprism.renderAbundancePlot = function(config) {
        const points = config.points.filter(function(p) { return p.value !== null && p.value > 0; });
        if (points.length === 0) {
            showMessage(config, 'This contrast has no positive per-sample values for the feature.', true);
            return;
        }
        const plot = new LABKEY.vis.Plot({
            renderTo: config.renderTo,
            rendererType: 'd3',
            width: Math.min(plotWidth(config.renderTo), 200 + 150 * config.arms.length),
            height: PLOT_HEIGHT,
            labels: {
                x: {value: config.xLabel || ''},
                y: {value: 'Abundance (log scale)'}
            },
            layers: [new LABKEY.vis.Layer({
                data: points,
                geom: new LABKEY.vis.Geom.Point({size: 4, opacity: 0.85, color: '#3366cc', position: 'jitter'}),
                aes: {
                    x: 'arm',
                    y: 'value',
                    hoverText: function(row) {
                        return row.sample + '\n' + row.arm + '\nabundance: ' + formatNumber(row.value);
                    }
                }
            })],
            scales: {
                x: {scaleType: 'discrete', domain: config.arms},
                y: {scaleType: 'continuous', trans: 'log'}
            }
        });
        plot.render();
    };

})();
