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

import java.util.Date;

/** A row of skylineprism.AnalysisRun, one Skyline-PRISM output directory. */
public record PrismRun(int id, String container, String name, String filePath, String publishId, String prismVersion,
                       Date processingDate, String host, String parameters, Integer sampleCount, Integer peptideCount,
                       Integer proteinCount, Integer proteinGroupCount, Date created)
{
}
