/*
 * Copyright (c) 2026 LabKey Corporation
 *
 * Licensed under the Apache License, Version 2.0: http://www.apache.org/licenses/LICENSE-2.0
 */
/**
 * Plots of the results that Skyline-PRISM computed. The values are the imported values. The display changes are the
 * -log10 of the adjusted p-value on the volcano plot's y-axis, the log scale of the abundance plot's y-axis, 4-digit
 * rounding in the hover text, and leaving out points that a log axis cannot place. The volcano plot colors a result as a
 * hit with the rule and the thresholds that Skyline-PRISM was run with.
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

    // The colors, the guides, the p-value floor, the headroom, the proportions and the labeled hits follow the volcano
    // plot of Skyline-PRISM's quant report.
    const UP_COLOR = '#d62728';
    const DOWN_COLOR = '#1f77b4';
    const NO_DIRECTION_COLOR = '#3a3a3a';
    const OTHER_COLOR = '#b8c4d0';
    const POINT_COLOR = '#3366cc';
    const GUIDE_COLOR = '#7f7f7f';
    const MIN_P_VALUE = 1e-300;
    const HEADROOM = 0.12;
    // The fraction of the data range left free at each end of an axis.
    const X_PADDING = 0.05;
    const Y_PADDING = 0.075;
    // Skyline-PRISM draws the plot as an image of 1100 x 780 pixels. The sizes below are for that width and are
    // scaled to the width of the plot, so the labels take the same share of the plot and the same hits are labeled.
    const REFERENCE_WIDTH = 1100;
    const REFERENCE_HEIGHT = 780;
    const OTHER_RADIUS = 4.5;
    const HIT_RADIUS = 7;
    const TICK_FONT_SIZE = 20;
    const AXIS_LABEL_FONT_SIZE = 26;
    const TITLE_FONT_SIZE = 26;
    // Room for the title above the plot area and for the tick labels and the axis labels beside it.
    const VOLCANO_MARGINS = {top: 60, right: 25, bottom: 100, left: 115};
    const X_LABEL_OFFSET = 75;
    const Y_LABEL_OFFSET = 75;
    const TITLE_OFFSET = 35;

    const LABELED_HITS = 10;
    const LABEL_CANDIDATES_PER_LABEL = 5;
    const LABEL_FONT_SIZE = 20;
    const LABEL_GAP = 4;
    const LABEL_OWNERSHIP_MARGIN = 1.2;
    // Where a label is put relative to its point, in the order the places are tried.
    const LABEL_SIDES = ['above', 'aboveRight', 'aboveLeft', 'below', 'right', 'left'];

    // The opacity of the enrichment terms and of the volcano hit labels that are not part of the selected term.
    const UNSELECTED_OPACITY = 0.35;
    // The color of the volcano points that are not part of the selected term. Lighter than OTHER_COLOR.
    const UNSELECTED_POINT_COLOR = '#dcdcdc';
    // The separator of the names in a gene value of differential.csv that holds more than one name.
    const RESULT_GENE_SEPARATOR = ' / ';
    // The separator of the names in the Genes value of an enrichment term.
    const TERM_GENE_SEPARATOR = ';';

    function splitNames(value, separator) {
        if (value === null || value === undefined) {
            return [];
        }
        return String(value).split(separator).map(function(name) { return name.trim(); })
                .filter(function(name) { return name.length > 0; });
    }

    function isNumber(value) {
        return typeof value === 'number' && isFinite(value);
    }

    function integersBetween(from, to) {
        const values = [];
        for (let v = Math.ceil(from); v <= Math.floor(to); v++) {
            values.push(v);
        }
        return values;
    }

    function pointLayer(points, color, opacity, radius, pLabel) {
        return new LABKEY.vis.Layer({
            data: points,
            geom: new LABKEY.vis.Geom.Point({size: radius, opacity: opacity, color: color}),
            aes: {
                x: 'log2Fc',
                y: 'y',
                hoverText: function(row) {
                    return row.name + '\nlog2 fold change: ' + formatNumber(row.log2Fc)
                            + '\n' + pLabel + ': ' + formatNumber(row.p);
                },
                pointClickFn: function(event, row) {
                    window.location = featureUrl(row.id);
                }
            }
        });
    }

    function overlaps(a, b) {
        return a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;
    }

    function centerDistance(box, x, y) {
        const dx = (box.left + box.right) / 2 - x;
        const dy = (box.top + box.bottom) / 2 - y;
        return Math.sqrt(dx * dx + dy * dy);
    }

    /**
     * Chooses which hits are labeled and on which side, as Skyline-PRISM's PlaceVolcanoLabels does. The hits are taken
     * strongest first. A label goes in the first place where it is inside the plot area, clear of every label already
     * placed and of every hit's point, and nearer its own point than any other. A hit with no such place is left out and
     * the next one is tried, until maxLabels are placed. A place that a later hit's label would take is tried last.
     * points - [{x, y, width, height}] in pixels with y downward, the size being that of the hit's label
     * bounds - {left, top, right, bottom} of the plot area
     * returns [{index, box}]
     */
    function placeVolcanoLabels(points, bounds, markerRadius, labelGap, maxLabels) {
        const marks = points.map(function(p) {
            return {left: p.x - markerRadius, top: p.y - markerRadius, right: p.x + markerRadius, bottom: p.y + markerRadius};
        });
        const gap = markerRadius + labelGap;
        const lean = markerRadius / 2;
        function boxFor(k, side) {
            const p = points[k];
            const w = p.width;
            const h = p.height;
            switch (side) {
                case 'above': return {left: p.x - w / 2, top: p.y - gap - h, right: p.x + w / 2, bottom: p.y - gap};
                case 'aboveRight': return {left: p.x + lean, top: p.y - gap - h, right: p.x + lean + w, bottom: p.y - gap};
                case 'aboveLeft': return {left: p.x - lean - w, top: p.y - gap - h, right: p.x - lean, bottom: p.y - gap};
                case 'below': return {left: p.x - w / 2, top: p.y + gap, right: p.x + w / 2, bottom: p.y + gap + h};
                case 'right': return {left: p.x + gap, top: p.y - h / 2, right: p.x + gap + w, bottom: p.y + h / 2};
                default: return {left: p.x - gap - w, top: p.y - h / 2, right: p.x - gap, bottom: p.y + h / 2};
            }
        }
        const candidates = Math.min(points.length, maxLabels * LABEL_CANDIDATES_PER_LABEL);
        const natural = [];
        for (let k = 0; k < candidates; k++) {
            natural.push(boxFor(k, 'above'));
        }
        const placed = [];
        function clear(i, box, considerate) {
            if (box.left < bounds.left || box.right > bounds.right || box.top < bounds.top || box.bottom > bounds.bottom) {
                return false;
            }
            if (placed.some(function(p) { return overlaps(box, p.box); })) {
                return false;
            }
            const own = LABEL_OWNERSHIP_MARGIN * centerDistance(box, points[i].x, points[i].y);
            for (let k = 0; k < points.length; k++) {
                if (k !== i && (overlaps(box, marks[k]) || centerDistance(box, points[k].x, points[k].y) < own)) {
                    return false;
                }
            }
            if (considerate) {
                const stillToLabel = maxLabels - placed.length - 1;
                for (let k = i + 1; k < candidates && k <= i + stillToLabel; k++) {
                    if (overlaps(box, natural[k])) {
                        return false;
                    }
                }
            }
            return true;
        }
        for (let i = 0; i < candidates && placed.length < maxLabels; i++) {
            let chosen = null;
            [true, false].forEach(function(considerate) {
                LABEL_SIDES.forEach(function(side) {
                    if (chosen === null) {
                        const box = boxFor(i, side);
                        if (clear(i, box, considerate)) {
                            chosen = box;
                        }
                    }
                });
            });
            if (chosen !== null) {
                placed.push({index: i, box: chosen});
            }
        }
        return placed;
    }

    /**
     * Draws the guides of the hit rule and the names of the strongest hits over a rendered volcano plot, and makes the
     * title and the axis labels bold. LABKEY.vis has no geom for a line across the plot area or for text at a point.
     * hits - the hits, strongest first
     * scale - the width of the plot as a fraction of REFERENCE_WIDTH
     */
    function drawVolcanoOverlay(plot, renderTo, rule, hits, scale) {
        const grid = plot.grid;
        const xScale = plot.scales && plot.scales.x ? plot.scales.x.scale : null;
        const yScale = plot.scales && plot.scales.yLeft ? plot.scales.yLeft.scale : null;
        if (!grid || !xScale || !yScale || typeof d3 === 'undefined') {
            return;
        }
        const svg = d3.select('#' + renderTo).select('svg');
        svg.selectAll('.' + renderTo + '-labels text').style('font-weight', 'bold');
        const overlay = svg.append('g').attr('aria-hidden', 'true').style('pointer-events', 'none');
        function line(x1, y1, x2, y2) {
            overlay.append('line').attr('x1', x1).attr('y1', y1).attr('x2', x2).attr('y2', y2)
                    .attr('stroke', GUIDE_COLOR).attr('stroke-width', 2);
        }
        function vertical(value) {
            const x = xScale(value);
            if (x >= grid.leftEdge && x <= grid.rightEdge) {
                line(x, grid.topEdge, x, grid.bottomEdge);
            }
        }
        if (isNumber(rule.alpha) && rule.alpha > 0) {
            // A cut of 0 has no vertical guides. A line at 0 would look like a threshold.
            if (isNumber(rule.minLog2Fc) && rule.minLog2Fc > 0) {
                vertical(-rule.minLog2Fc);
                vertical(rule.minLog2Fc);
            }
            const y = yScale(-Math.log10(rule.alpha));
            if (y >= grid.topEdge && y <= grid.bottomEdge) {
                line(grid.leftEdge, y, grid.rightEdge, y);
            }
        }
        // The size of a bold label is estimated, as in Skyline-PRISM, so the layout does not depend on the font.
        const fontSize = LABEL_FONT_SIZE * scale;
        const points = hits.map(function(hit) {
            return {
                x: xScale(hit.log2Fc),
                y: yScale(hit.y),
                width: 0.62 * fontSize * Math.max(1, hit.name.length),
                height: 1.1 * fontSize
            };
        });
        const bounds = {left: grid.leftEdge, top: grid.topEdge, right: grid.rightEdge, bottom: grid.bottomEdge};
        placeVolcanoLabels(points, bounds, HIT_RADIUS * scale, LABEL_GAP * scale, LABELED_HITS).forEach(function(label) {
            overlay.append('text').datum(hits[label.index]).attr('class', 'skylineprism-hit-label').attr('x', (label.box.left + label.box.right) / 2).attr('y', label.box.bottom - 0.2 * fontSize)
                    .attr('text-anchor', 'middle').style('font-size', fontSize + 'px').style('font-weight', 'bold')
                    .style('fill', '#111111').text(hits[label.index].name);
        });
    }

    /**
     * Grays out the points of the volcano plot that have no gene of an enrichment term, and fades the labels of those
     * hits. The points that have one keep their color and are moved in front of the other points of their layer.
     * svg - the d3 selection of the plot's svg element
     * term - the term, with its gene names in genes, or null to display every point as drawn
     * returns {results, genes}, the number of points that have a gene of the term and the number of the term's genes
     *     that a point has
     */
    function markVolcanoPoints(svg, term) {
        const termGenes = new Set(term === null ? [] : term.genes);
        const foundGenes = new Set();
        let results = 0;
        function inTerm(point) {
            const genes = point.genes.filter(function(gene) { return termGenes.has(gene); });
            genes.forEach(function(gene) { foundGenes.add(gene); });
            return genes.length > 0;
        }
        svg.selectAll('a.point').each(function(point) {
            const path = this.querySelector('path');
            if (!path || !point || !point.genes) {
                return;
            }
            // The color that the point was drawn with, which differs between hits up, hits down and the other results.
            if (!path.hasAttribute('data-color')) {
                path.setAttribute('data-color', path.getAttribute('fill'));
            }
            const selected = term !== null && inTerm(point);
            if (selected) {
                results++;
                this.parentNode.appendChild(this);
            }
            const color = term === null || selected ? path.getAttribute('data-color') : UNSELECTED_POINT_COLOR;
            path.setAttribute('fill', color);
            path.setAttribute('stroke', color);
        });
        svg.selectAll('text.skylineprism-hit-label').attr('opacity', function(hit) {
            return term === null || hit.genes.some(function(gene) { return termGenes.has(gene); }) ? 1 : UNSELECTED_OPACITY;
        });
        return {results: results, genes: foundGenes.size};
    }

    /**
     * A volcano plot of one contrast. log2 fold change on the x-axis, -log10 of the p-value that the hit rule tests on
     * the y-axis. A click on a point opens the feature page.
     * config.renderTo - the id of the element to draw into
     * config.messageId - the id of the status element for messages
     * config.contrastId - the Id of the Contrast row
     * config.title - the title above the plot
     * config.xLabel - the x-axis label
     * config.rule - {alpha, minLog2Fc, rawP, corrected}, Skyline-PRISM's hit rule. A result is a hit when its p-value
     *     is below alpha and its absolute log2 fold change is at least minLog2Fc. The p-value is the adjusted one
     *     unless rawP is true. A hit is red when the change is positive and blue when it is negative. Without alpha,
     *     every point has the same color and no guide is drawn.
     * config.onMark - called with the term and the result of markVolcanoPoints each time a term is marked, also when
     *     the term was chosen before the plot was drawn
     * returns {markTerm(term)}, which fades the points that have no gene of the term, or displays every point as
     *     drawn for null
     */
    LABKEY.skylineprism.renderVolcanoPlot = function(config) {
        // The svg element of the plot, set once the plot is drawn. A term chosen before that is marked when the plot
        // is drawn.
        let svg = null;
        let markedTerm = null;
        function markTerm(term) {
            markedTerm = term;
            if (svg !== null) {
                const marked = markVolcanoPoints(svg, term);
                if (config.onMark) {
                    config.onMark(term, marked);
                }
            }
        }
        const rule = config.rule || {};
        const hasHitRule = isNumber(rule.alpha) && rule.alpha > 0;
        const minLog2Fc = isNumber(rule.minLog2Fc) ? rule.minLog2Fc : 0;
        const pColumn = rule.rawP ? 'PValue' : 'AdjPValue';
        const adjusted = !rule.rawP && rule.corrected !== false;
        const pLabel = adjusted ? 'adjusted p-value' : 'p-value';
        LABKEY.Query.selectRows({
            schemaName: 'skylineprism',
            queryName: 'DifferentialResult',
            columns: 'Id,FeatureId,Label,Gene,Accession,Log2Fc,' + pColumn,
            filterArray: [LABKEY.Filter.create('ContrastId', config.contrastId)],
            maxRows: -1,
            requiredVersion: 9.1,
            success: function(response) {
                showMessage(config, '', false);
                const points = [];
                let skipped = 0;
                response.rows.forEach(function(row) {
                    const log2Fc = row.Log2Fc.value;
                    const p = row[pColumn].value;
                    if (!isNumber(log2Fc) || !isNumber(p)) {
                        skipped++;
                        return;
                    }
                    points.push({
                        id: row.Id.value,
                        name: String(row.Label.value || row.Gene.value || row.Accession.value || row.FeatureId.value),
                        genes: splitNames(row.Gene.value, RESULT_GENE_SEPARATOR),
                        log2Fc: log2Fc,
                        p: p,
                        y: -Math.log10(Math.max(p, MIN_P_VALUE)),
                        hit: hasHitRule && p < rule.alpha && Math.abs(log2Fc) >= minLog2Fc
                    });
                });
                if (points.length === 0) {
                    showMessage(config, 'No result of this contrast has both a log2 fold change and a p-value.', true);
                    return;
                }
                const hits = points.filter(function(p) { return p.hit; });
                const width = plotWidth(config.renderTo);
                const scale = width / REFERENCE_WIDTH;
                const layers = [];
                if (hasHitRule) {
                    // The hits are the later layers, so they are drawn over the other points.
                    [
                        [points.filter(function(p) { return !p.hit; }), OTHER_COLOR, 0.7, OTHER_RADIUS * scale],
                        [hits.filter(function(p) { return p.log2Fc > 0; }), UP_COLOR, 1, HIT_RADIUS * scale],
                        [hits.filter(function(p) { return p.log2Fc < 0; }), DOWN_COLOR, 1, HIT_RADIUS * scale],
                        [hits.filter(function(p) { return p.log2Fc === 0; }), NO_DIRECTION_COLOR, 1, HIT_RADIUS * scale]
                    ].forEach(function(series) {
                        if (series[0].length > 0) {
                            layers.push(pointLayer(series[0], series[1], series[2], series[3], pLabel));
                        }
                    });
                }
                else {
                    layers.push(pointLayer(points, POINT_COLOR, 0.85, OTHER_RADIUS * scale, pLabel));
                }
                const xs = points.map(function(p) { return p.log2Fc; });
                const ys = points.map(function(p) { return p.y; });
                const minX = Math.min.apply(null, xs);
                const maxX = Math.max.apply(null, xs);
                const minY = Math.min.apply(null, ys);
                const maxY = Math.max.apply(null, ys);
                const xPad = X_PADDING * (maxX - minX || 1);
                const yPad = Y_PADDING * (maxY - minY || 1);
                const xDomain = [minX - xPad, maxX + xPad];
                const bottomY = minY - yPad;
                // Room above the strongest hits for their labels.
                const topY = maxY + yPad + (hits.length > 0 ? HEADROOM * (maxY + yPad - bottomY) : 0);
                function scaled(value) {
                    return Math.round(value * scale);
                }
                const plot = new LABKEY.vis.Plot({
                    renderTo: config.renderTo,
                    rendererType: 'd3',
                    width: width,
                    height: Math.round(width * REFERENCE_HEIGHT / REFERENCE_WIDTH),
                    margins: {top: scaled(VOLCANO_MARGINS.top), right: scaled(VOLCANO_MARGINS.right),
                        bottom: scaled(VOLCANO_MARGINS.bottom), left: scaled(VOLCANO_MARGINS.left)},
                    labels: {
                        main: {value: config.title || '', position: scaled(TITLE_OFFSET), fontSize: scaled(TITLE_FONT_SIZE)},
                        x: {value: config.xLabel || 'log2 fold change', position: scaled(X_LABEL_OFFSET), fontSize: scaled(AXIS_LABEL_FONT_SIZE)},
                        y: {value: '-log10(' + pLabel + ')', position: scaled(Y_LABEL_OFFSET), fontSize: scaled(AXIS_LABEL_FONT_SIZE)}
                    },
                    layers: layers,
                    scales: {
                        x: {scaleType: 'continuous', domain: xDomain, tickValues: integersBetween(xDomain[0], xDomain[1]),
                            fontSize: scaled(TICK_FONT_SIZE)},
                        y: {scaleType: 'continuous', domain: [bottomY, topY], tickValues: integersBetween(bottomY, topY),
                            fontSize: scaled(TICK_FONT_SIZE)}
                    }
                });
                plot.render();
                // The strongest hits first, by significance and then by the size of the change.
                const ordered = hits.slice().sort(function(a, b) {
                    return b.y - a.y || Math.abs(b.log2Fc) - Math.abs(a.log2Fc);
                });
                drawVolcanoOverlay(plot, config.renderTo, rule, ordered, scale);
                if (skipped > 0) {
                    showMessage(config, skipped + (skipped === 1 ? ' result is' : ' results are') + ' not plotted. A point needs a log2 fold change and a p-value.', false);
                }
                if (typeof d3 !== 'undefined') {
                    svg = d3.select('#' + config.renderTo).select('svg');
                    if (markedTerm !== null) {
                        markTerm(markedTerm);
                    }
                }
            },
            failure: function(error) {
                showMessage(config, 'The results could not be loaded. ' + (error && error.exception ? error.exception : ''), true);
            }
        });
        return {markTerm: markTerm};
    };

    // The number of terms, the order, the shortened names, the p-value floor and the colors follow the enrichment bar
    // charts of Skyline-PRISM's quant report.
    const SVG_NS = 'http://www.w3.org/2000/svg';
    const ENRICHMENT_TOP_TERMS = 15;
    const TERM_NAME_LENGTH = 45;
    const POOLED_COLOR = '#2ca02c';
    const BAR_HEIGHT = 26;
    const BAR_GAP = 10;
    const TERM_FONT_SIZE = 14;
    // The directions in display order. Terms with no direction are from one list of every hit.
    const ENRICHMENT_DIRECTIONS = [
        {key: 'up', color: UP_COLOR, phrase: 'higher in'},
        {key: 'down', color: DOWN_COLOR, phrase: 'lower in'},
        {key: 'pooled', color: POOLED_COLOR, phrase: null}
    ];

    function svgElement(name, attributes, text) {
        const el = document.createElementNS(SVG_NS, name);
        Object.keys(attributes || {}).forEach(function(key) {
            el.setAttribute(key, attributes[key]);
        });
        if (text !== undefined) {
            el.textContent = text;
        }
        return el;
    }

    /** The step between axis ticks that gives at most about 12 ticks. */
    function tickStep(max) {
        const steps = [1, 2, 5, 10, 20, 50, 100];
        for (let i = 0; i < steps.length; i++) {
            if (max / steps[i] <= 12) {
                return steps[i];
            }
        }
        return 100;
    }

    /**
     * One horizontal bar per term, the most significant at the top. -log10 of the p-value on the x-axis. A click on a
     * bar or on its term name, or Enter or Space on a focused term, calls onSelect with the term. The element of each
     * term is set on the term as element.
     * terms - [{name, source, termId, p, fold, size}], most significant first
     */
    function enrichmentBarChart(terms, color, width, description, onSelect) {
        // A term name takes at most half the width of the chart.
        const nameLength = Math.max(10, Math.min(TERM_NAME_LENGTH, Math.floor((width * 0.5 - 20) / (TERM_FONT_SIZE * 0.56))));
        const longest = Math.max.apply(null, terms.map(function(t) { return Math.min(t.name.length, nameLength); }));
        const left = Math.min(Math.round(width * 0.5), Math.round(longest * TERM_FONT_SIZE * 0.56) + 20);
        const right = 25;
        const top = 10;
        const axisHeight = 60;
        const plotHeight = terms.length * (BAR_HEIGHT + BAR_GAP) + BAR_GAP;
        const values = terms.map(function(t) { return -Math.log10(Math.max(t.p, MIN_P_VALUE)); });
        const step = tickStep(Math.max.apply(null, values));
        const maxX = Math.max(step, Math.ceil(Math.max.apply(null, values) / step) * step);
        const plotWidthPx = width - left - right;
        function x(value) {
            return left + value / maxX * plotWidthPx;
        }
        const svg = svgElement('svg', {width: width, height: top + plotHeight + axisHeight, role: 'group', 'aria-label': description});
        for (let tick = 0; tick <= maxX; tick += step) {
            svg.appendChild(svgElement('line', {x1: x(tick), y1: top, x2: x(tick), y2: top + plotHeight, stroke: '#e6e6e6', 'stroke-width': 1}));
            svg.appendChild(svgElement('line', {x1: x(tick), y1: top + plotHeight, x2: x(tick), y2: top + plotHeight + 6, stroke: '#000000', 'stroke-width': 1.5}));
            svg.appendChild(svgElement('text', {x: x(tick), y: top + plotHeight + 24, 'text-anchor': 'middle', 'font-size': TERM_FONT_SIZE}, String(tick)));
        }
        terms.forEach(function(term, i) {
            const y = top + BAR_GAP + i * (BAR_HEIGHT + BAR_GAP);
            const hover = term.name + '\n' + [term.source, term.termId].filter(Boolean).join(' ')
                    + '\np-value: ' + formatNumber(term.p)
                    + (isNumber(term.fold) ? '\nfold enrichment: ' + formatNumber(term.fold) : '')
                    + (isNumber(term.size) ? '\ngenes: ' + term.size : '');
            const shortName = term.name.length <= nameLength ? term.name : term.name.substring(0, nameLength - 1) + '...';
            const group = svgElement('g', {'class': 'skylineprism-term', tabindex: 0, role: 'button', 'aria-pressed': 'false',
                'aria-label': term.name + ', p-value ' + formatNumber(term.p)});
            group.appendChild(svgElement('title', {}, hover));
            group.appendChild(svgElement('text', {x: left - 10, y: y + BAR_HEIGHT / 2 + TERM_FONT_SIZE * 0.35, 'text-anchor': 'end',
                'font-size': TERM_FONT_SIZE}, shortName));
            group.appendChild(svgElement('rect', {x: left, y: y, width: Math.max(1, x(values[i]) - left), height: BAR_HEIGHT, fill: color,
                stroke: '#222222', 'stroke-width': 1}));
            group.addEventListener('click', function() {
                onSelect(term);
            });
            group.addEventListener('keydown', function(event) {
                if (event.key === 'Enter' || event.key === ' ') {
                    event.preventDefault();
                    onSelect(term);
                }
            });
            term.element = group;
            svg.appendChild(group);
        });
        svg.appendChild(svgElement('line', {x1: left, y1: top, x2: left, y2: top + plotHeight, stroke: '#000000', 'stroke-width': 2}));
        svg.appendChild(svgElement('line', {x1: left, y1: top + plotHeight, x2: width - right, y2: top + plotHeight, stroke: '#000000', 'stroke-width': 2}));
        svg.appendChild(svgElement('text', {x: left + plotWidthPx / 2, y: top + plotHeight + 50, 'text-anchor': 'middle',
            'font-size': TERM_FONT_SIZE + 2, 'font-weight': 'bold'}, '-log10 p (g:SCS)'));
        return svg;
    }

    /**
     * The enrichment terms of one contrast as bar charts, one chart for each direction that has terms. The most
     * significant terms of a direction are in its chart, and every term is in the Enrichment Terms grid.
     * config.renderTo - the id of the element to draw into
     * config.messageId - the id of the status element for messages
     * config.contrastId - the Id of the Contrast row
     * config.contrastName - the name of the contrast
     * config.higherIn - what a positive change is higher in, or null if that is not known
     * config.onSelect - called with the term when a term is selected, and with null when the selected term is selected
     *     again. A term has {direction, termId, name, genes}
     * returns {select(term)}, which displays a term as selected, or no term for null, without calling onSelect
     */
    LABKEY.skylineprism.renderEnrichmentPlots = function(config) {
        const charted = [];
        let selected = null;
        function select(term) {
            selected = term;
            charted.forEach(function(t) {
                t.element.setAttribute('aria-pressed', String(t === term));
                t.element.setAttribute('opacity', term === null || t === term ? 1 : UNSELECTED_OPACITY);
            });
        }
        function toggle(term) {
            const next = term === selected ? null : term;
            select(next);
            if (config.onSelect) {
                config.onSelect(next);
            }
        }
        LABKEY.Query.selectRows({
            schemaName: 'skylineprism',
            queryName: 'EnrichmentTerm',
            columns: 'Id,Direction,Source,TermId,TermName,PValue,FoldEnrichment,IntersectionSize,Genes',
            filterArray: [LABKEY.Filter.create('ContrastId', config.contrastId)],
            sort: 'PValue,Id',
            maxRows: -1,
            requiredVersion: 9.1,
            success: function(response) {
                const container = document.getElementById(config.renderTo);
                const byDirection = {};
                response.rows.forEach(function(row) {
                    if (!isNumber(row.PValue.value) || !row.TermName.value) {
                        return;
                    }
                    const direction = row.Direction.value === 'up' || row.Direction.value === 'down' ? row.Direction.value : 'pooled';
                    (byDirection[direction] = byDirection[direction] || []).push({
                        direction: direction,
                        genes: splitNames(row.Genes.value, TERM_GENE_SEPARATOR),
                        name: String(row.TermName.value),
                        source: row.Source.value,
                        termId: row.TermId.value,
                        p: row.PValue.value,
                        fold: row.FoldEnrichment.value,
                        size: row.IntersectionSize.value
                    });
                });
                const width = plotWidth(config.renderTo);
                let charts = 0;
                ENRICHMENT_DIRECTIONS.forEach(function(direction) {
                    const terms = byDirection[direction.key];
                    if (!terms) {
                        return;
                    }
                    // "Higher in Treated" when the direction and what it is higher in are both known.
                    let name = null;
                    if (direction.phrase !== null) {
                        name = config.higherIn ? direction.phrase + ' ' + config.higherIn
                                : (direction.key === 'up' ? 'positive change' : 'negative change');
                    }
                    const count = terms.length + (terms.length === 1 ? ' term' : ' terms');
                    const heading = document.createElement('h4');
                    heading.textContent = name === null ? 'Enriched terms (' + terms.length + ')'
                            : name.charAt(0).toUpperCase() + name.substring(1) + ': ' + count;
                    container.appendChild(heading);
                    const shown = terms.slice(0, ENRICHMENT_TOP_TERMS);
                    const description = 'Bar chart of the ' + shown.length + ' most significant enriched terms'
                            + (name === null ? '' : ', ' + name) + ', of ' + config.contrastName
                            + '. Every term is in the Enrichment Terms grid below.';
                    container.appendChild(enrichmentBarChart(shown, direction.color, width, description, toggle));
                    Array.prototype.push.apply(charted, shown);
                    charts++;
                });
                showMessage(config, charts === 0 ? 'No enrichment terms were imported for this contrast.' : '', false);
            },
            failure: function(error) {
                showMessage(config, 'The enrichment terms could not be loaded. ' + (error && error.exception ? error.exception : ''), false);
            }
        });
        return {select: select};
    };

    /**
     * Filters the grid of enrichment terms to one term, or removes that filter for null. The term is found by its id,
     * or by its name when it has no id.
     */
    function filterTermsGrid(regionName, term, filtered) {
        const region = LABKEY.DataRegions ? LABKEY.DataRegions[regionName] : null;
        if (!region) {
            return null;
        }
        if (term === null) {
            if (filtered !== null) {
                region.clearFilter(filtered.getColumnName());
            }
            return null;
        }
        const filter = term.termId ? LABKEY.Filter.create('TermId', term.termId) : LABKEY.Filter.create('TermName', term.name);
        region.replaceFilter(filter, filtered || undefined);
        return filter;
    }

    /**
     * The volcano plot and the enrichment charts of one contrast. Selecting a term in a chart fades the points of the
     * volcano plot that have none of the term's genes, and filters the Enrichment Terms grid to the term.
     * config.volcano - the config of renderVolcanoPlot
     * config.enrichment - the config of renderEnrichmentPlots, or null when the contrast has no enrichment terms
     * config.markMessageId - the id of the status element that says which term is marked
     * config.termsRegionName - the name of the data region of the Enrichment Terms grid
     */
    LABKEY.skylineprism.renderContrastPlots = function(config) {
        const markMessage = document.getElementById(config.markMessageId);
        let enrichment = null;
        let gridFilter = null;
        function selectTerm(term) {
            volcano.markTerm(term);
            gridFilter = filterTermsGrid(config.termsRegionName, term, gridFilter);
        }
        function showMarked(term, marked) {
            markMessage.textContent = '';
            if (term === null) {
                return;
            }
            const unmatched = term.genes.length - marked.genes;
            markMessage.appendChild(document.createTextNode('Highlighted ' + marked.results
                    + (marked.results === 1 ? ' result' : ' results') + ' with a gene of ' + term.name
                    + (term.termId ? ' (' + term.termId + ')' : '') + '.'
                    + (unmatched > 0 ? ' ' + unmatched + ' of its ' + term.genes.length + ' genes match no result.' : '') + ' '));
            const clear = document.createElement('a');
            clear.href = '#';
            clear.className = 'labkey-text-link';
            clear.textContent = 'Clear';
            clear.addEventListener('click', function(event) {
                event.preventDefault();
                enrichment.select(null);
                selectTerm(null);
            });
            markMessage.appendChild(clear);
        }
        const volcano = LABKEY.skylineprism.renderVolcanoPlot(Object.assign({}, config.volcano, {onMark: showMarked}));
        if (config.enrichment) {
            enrichment = LABKEY.skylineprism.renderEnrichmentPlots(Object.assign({}, config.enrichment, {onSelect: selectTerm}));
        }
    };

    /**
     * The grid of the enrichment terms of one contrast. The grid is loaded in the page, so a filter that a selected
     * term sets does not reload the page and the marks on the volcano plot stay.
     * config.renderTo - the id of the element to draw into
     * config.regionName - the name of the data region
     * config.contrastId - the Id of the Contrast row
     * config.columns - the names of the columns to display
     * config.maxRows - the number of rows on a page
     */
    LABKEY.skylineprism.renderEnrichmentTermsGrid = function(config) {
        new LABKEY.QueryWebPart({
            renderTo: config.renderTo,
            dataRegionName: config.regionName,
            schemaName: 'skylineprism',
            queryName: 'EnrichmentTerm',
            filters: [LABKEY.Filter.create('ContrastId', config.contrastId)],
            columns: config.columns.join(','),
            maxRows: config.maxRows,
            showDetailsColumn: false,
            frame: 'none'
        });
    };

    // Room for the tick labels and the axis labels beside the plot area.
    const TREND_MARGINS = {top: 25, right: 30, bottom: 70, left: 90};
    // The right margin when the points are colored by an annotation, for the legend of its values.
    const TREND_LEGEND_MARGIN = 200;
    // The colors of the values of the annotation that the points are colored by. The Okabe-Ito colors, which stay
    // distinct for a reader with a color vision deficiency, and two more for a ninth and a tenth value.
    const TREND_GROUP_COLORS = ['#0072B2', '#D55E00', '#009E73', '#CC79A7', '#E69F00', '#56B4E9', '#000000', '#999999', '#882255', '#F0E442'];
    // The group of a sample that has no value of the annotation.
    const TREND_NO_VALUE = '(no value)';
    // With fewer tick values than this in the range of the data, the plot library chooses the ticks.
    const TREND_MIN_TICKS = 3;

    /** @return the values 1, 2 and 5 times each power of ten that lie between min and max, for the ticks of a log axis */
    function logTicks(min, max) {
        const ticks = [];
        for (let exponent = Math.floor(Math.log10(min)); exponent <= Math.ceil(Math.log10(max)); exponent++) {
            [1, 2, 5].forEach(function(factor) {
                const tick = factor * Math.pow(10, exponent);
                if (tick >= min && tick <= max) {
                    ticks.push(tick);
                }
            });
        }
        return ticks;
    }

    /**
     * The abundance of one feature in each sample against the sample's value of the trend column of a trend contrast.
     * config.renderTo - the id of the element to draw into
     * config.messageId - the id of the status element for messages
     * config.points - [{x, sample, value}], x the value of the trend column and value the abundance on the linear scale
     * config.xLabel - the name of the trend column
     * config.points - each point also has annotations, the sample's annotation values by name
     * config.samplesWithoutNumber - for each sample type, the number of samples left out because their value of the
     *                               column is not a number
     * config.colorById - the id of the select element that chooses the annotation the points are colored by
     */
    LABKEY.skylineprism.renderTrendPlot = function(config) {
        const points = config.points.filter(function(p) { return isNumber(p.x) && isNumber(p.value) && p.value > 0; });
        const withoutNumber = config.samplesWithoutNumber || {};
        const types = Object.keys(withoutNumber).sort();
        const notPlotted = types.reduce(function(sum, type) { return sum + withoutNumber[type]; }, 0);
        const notPositive = config.points.length - points.length;
        const notes = [];
        if (notPlotted > 0) {
            notes.push(notPlotted + (notPlotted === 1 ? ' sample has' : ' samples have') + ' no number for ' + config.xLabel
                    + (notPlotted === 1 ? ' and is' : ' and are') + ' not plotted ('
                    + types.map(function(type) { return withoutNumber[type] + ' ' + type; }).join(', ') + ').');
        }
        if (notPositive > 0) {
            notes.push(notPositive + (notPositive === 1 ? ' sample has' : ' samples have') + ' no abundance above 0, which a log axis cannot place.');
        }
        if (points.length === 0) {
            showMessage(config, 'No sample has a number for ' + config.xLabel + ' and an abundance above 0. ' + notes.join(' '), true);
            return;
        }
        const values = points.map(function(p) { return p.value; });
        const yTicks = logTicks(Math.min.apply(null, values), Math.max.apply(null, values));
        const colorBySelect = config.colorById ? document.getElementById(config.colorById) : null;

        // Draws the plot again each time another annotation is chosen for the color of the points.
        function draw() {
            const colorBy = colorBySelect ? colorBySelect.value : '';
            const groupOf = function(row) {
                const value = row.annotations ? row.annotations[colorBy] : null;
                return value === null || value === undefined || value === '' ? TREND_NO_VALUE : String(value);
            };
            const aes = {
                x: 'x',
                y: 'value',
                hoverText: function(row) {
                    return row.sample + '\n' + config.xLabel + ': ' + row.x + '\nabundance: ' + formatNumber(row.value)
                            + (colorBy ? '\n' + colorBy + ': ' + groupOf(row) : '');
                }
            };
            const scales = {
                x: {scaleType: 'continuous'},
                y: {scaleType: 'continuous', trans: 'log', tickFormat: function(value) { return value.toLocaleString('en-US'); }}
            };
            if (yTicks.length >= TREND_MIN_TICKS) {
                scales.y.tickValues = yTicks;
            }
            const margins = {top: TREND_MARGINS.top, right: TREND_MARGINS.right, bottom: TREND_MARGINS.bottom, left: TREND_MARGINS.left};
            let plotted = points;
            if (colorBy) {
                // The legend lists the groups in the order they are first met in the data. The points are put in the
                // order of each group's smallest value of the trend column, so the legend reads from left to right.
                const firstX = {};
                points.forEach(function(row) {
                    const group = groupOf(row);
                    firstX[group] = firstX[group] === undefined ? row.x : Math.min(firstX[group], row.x);
                });
                plotted = points.slice().sort(function(row1, row2) {
                    const group1 = groupOf(row1);
                    const group2 = groupOf(row2);
                    return firstX[group1] - firstX[group2] || group1.localeCompare(group2);
                });
                // A color for each value of the annotation, and a legend of the values to the right of the plot.
                aes.color = groupOf;
                scales.color = {scaleType: 'discrete', range: TREND_GROUP_COLORS};
                margins.right = TREND_LEGEND_MARGIN;
            }
            document.getElementById(config.renderTo).textContent = '';
            new LABKEY.vis.Plot({
                renderTo: config.renderTo,
                rendererType: 'd3',
                width: plotWidth(config.renderTo),
                height: PLOT_HEIGHT,
                margins: margins,
                labels: {
                    x: {value: config.xLabel, position: 45},
                    y: {value: 'Abundance (log scale)', position: 65}
                },
                layers: [new LABKEY.vis.Layer({
                    data: plotted,
                    geom: new LABKEY.vis.Geom.Point({size: 4, opacity: 0.85, color: POINT_COLOR}),
                    aes: aes
                })],
                scales: scales
            }).render();
        }

        if (colorBySelect) {
            colorBySelect.addEventListener('change', draw);
        }
        draw();
        showMessage(config, notes.join(' '), false);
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
