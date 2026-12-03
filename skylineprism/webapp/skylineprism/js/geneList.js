/*
 * Copyright (c) 2026 LabKey Corporation
 *
 * Licensed under the Apache License, Version 2.0: http://www.apache.org/licenses/LICENSE-2.0
 */
/**
 * The link at the end of a gene list that GeneListDisplayColumn writes. A click displays the names that are hidden, or
 * hides them again, and changes the text of the link. One handler on the document serves every list, including the
 * lists of a grid page that is loaded later.
 */
if (!LABKEY.skylineprism) {
    LABKEY.skylineprism = {};
}

(function() {

    if (LABKEY.skylineprism.geneListReady) {
        return;
    }
    LABKEY.skylineprism.geneListReady = true;

    document.addEventListener('click', function(event) {
        const link = event.target && event.target.closest ? event.target.closest('a.skylineprism-gene-toggle') : null;
        if (!link) {
            return;
        }
        event.preventDefault();
        const rest = link.parentElement.querySelector('.skylineprism-gene-rest');
        if (!rest) {
            return;
        }
        const expand = link.getAttribute('aria-expanded') !== 'true';
        rest.hidden = !expand;
        link.setAttribute('aria-expanded', String(expand));
        link.textContent = link.getAttribute(expand ? 'data-fewer' : 'data-more');
    });

})();
