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

package org.labkey.skylineprism.model;

/** A row of skylineprism.DifferentialResult, one feature tested in a contrast. */
public record PrismResult(int id, int contrastId, String featureId, String label, String gene, String protein, String accession,
                          Double log2Fc, Double fc, Double aveExpr, Double statistic, Double pValue, Double adjPValue,
                          Double meanA, Double meanB)
{
}
