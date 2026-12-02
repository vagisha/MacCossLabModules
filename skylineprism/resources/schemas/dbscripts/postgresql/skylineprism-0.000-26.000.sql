/*
 * Copyright (c) 2026 LabKey Corporation
 *
 * Licensed under the Apache License, Version 2.0: http://www.apache.org/licenses/LICENSE-2.0
 */

CREATE SCHEMA skylineprism;

-- One Skyline-PRISM output directory in the folder's file root.
CREATE TABLE skylineprism.AnalysisRun
(
    Id SERIAL NOT NULL,
    Container ENTITYID NOT NULL,
    Created TIMESTAMP,
    CreatedBy USERID,
    Modified TIMESTAMP,
    ModifiedBy USERID,

    Name VARCHAR(255) NOT NULL,
    -- Path of the output directory, relative to the folder's file root.
    FilePath VARCHAR(1000) NOT NULL,
    -- publish_id from panorama.json. NULL for a directory that was never published.
    PublishId VARCHAR(64),
    PrismVersion VARCHAR(50),
    ProcessingDate TIMESTAMP,
    Host VARCHAR(255),
    -- Contents of parameters.json.
    Parameters TEXT,
    SampleCount INT,
    PeptideCount INT,
    ProteinCount INT,
    ProteinGroupCount INT,

    CONSTRAINT PK_AnalysisRun PRIMARY KEY (Id),
    CONSTRAINT FK_AnalysisRun_Container FOREIGN KEY (Container) REFERENCES core.Containers (EntityId),
    CONSTRAINT UQ_AnalysisRun_Container_FilePath UNIQUE (Container, FilePath)
);

-- A report that the run was computed from. Each one is exported from a Skyline document.
CREATE TABLE skylineprism.AnalysisInput
(
    Id SERIAL NOT NULL,
    AnalysisRunId INT NOT NULL,
    SourceFile TEXT NOT NULL,
    -- File name of SourceFile without its extension. Matches the Skyline document's file name.
    DocumentName TEXT NOT NULL,

    CONSTRAINT PK_AnalysisInput PRIMARY KEY (Id),
    CONSTRAINT FK_AnalysisInput_AnalysisRun FOREIGN KEY (AnalysisRunId) REFERENCES skylineprism.AnalysisRun (Id) ON DELETE CASCADE
);
CREATE INDEX IX_AnalysisInput_AnalysisRunId ON skylineprism.AnalysisInput (AnalysisRunId);

CREATE TABLE skylineprism.Sample
(
    Id SERIAL NOT NULL,
    AnalysisRunId INT NOT NULL,
    -- sample_id from sample_metadata.csv, <ReplicateName>__@__<SourceDocument>.
    PrismSampleId TEXT NOT NULL,
    ReplicateName TEXT NOT NULL,
    SourceDocument TEXT,
    SampleType VARCHAR(50),
    Batch TEXT,
    AcquiredTime TIMESTAMP,
    RunOrder INT,

    CONSTRAINT PK_Sample PRIMARY KEY (Id),
    CONSTRAINT FK_Sample_AnalysisRun FOREIGN KEY (AnalysisRunId) REFERENCES skylineprism.AnalysisRun (Id) ON DELETE CASCADE,
    CONSTRAINT UQ_Sample_AnalysisRun_PrismSampleId UNIQUE (AnalysisRunId, PrismSampleId)
);

CREATE TABLE skylineprism.SampleAnnotation
(
    Id SERIAL NOT NULL,
    SampleId INT NOT NULL,
    Name VARCHAR(255) NOT NULL,
    Value TEXT,

    CONSTRAINT PK_SampleAnnotation PRIMARY KEY (Id),
    CONSTRAINT FK_SampleAnnotation_Sample FOREIGN KEY (SampleId) REFERENCES skylineprism.Sample (Id) ON DELETE CASCADE,
    CONSTRAINT UQ_SampleAnnotation_Sample_Name UNIQUE (SampleId, Name)
);

CREATE TABLE skylineprism.ProteinGroup
(
    Id SERIAL NOT NULL,
    AnalysisRunId INT NOT NULL,
    -- GroupID from protein_groups.csv, for example PG0001.
    PrismGroupId VARCHAR(50) NOT NULL,
    -- The four Leading columns hold a list separated by " / " when the group has proteins that cannot be told apart.
    LeadingProtein TEXT,
    LeadingAccession TEXT,
    LeadingGene TEXT,
    LeadingName TEXT,
    LeadingDescription TEXT,
    MemberProteins TEXT,
    SubsumedProteins TEXT,
    PeptideCount INT,
    UniquePeptideCount INT,
    RazorPeptideCount INT,
    AllMappedPeptideCount INT,

    CONSTRAINT PK_ProteinGroup PRIMARY KEY (Id),
    CONSTRAINT FK_ProteinGroup_AnalysisRun FOREIGN KEY (AnalysisRunId) REFERENCES skylineprism.AnalysisRun (Id) ON DELETE CASCADE,
    CONSTRAINT UQ_ProteinGroup_AnalysisRun_PrismGroupId UNIQUE (AnalysisRunId, PrismGroupId)
);

-- One cell of corrected_proteins.parquet. Value is on the linear scale.
CREATE TABLE skylineprism.ProteinAbundance
(
    Id BIGSERIAL NOT NULL,
    ProteinGroupId INT NOT NULL,
    SampleId INT NOT NULL,
    Value DOUBLE PRECISION,

    CONSTRAINT PK_ProteinAbundance PRIMARY KEY (Id),
    CONSTRAINT FK_ProteinAbundance_ProteinGroup FOREIGN KEY (ProteinGroupId) REFERENCES skylineprism.ProteinGroup (Id) ON DELETE CASCADE,
    CONSTRAINT FK_ProteinAbundance_Sample FOREIGN KEY (SampleId) REFERENCES skylineprism.Sample (Id) ON DELETE CASCADE
);
CREATE INDEX IX_ProteinAbundance_ProteinGroupId ON skylineprism.ProteinAbundance (ProteinGroupId);
CREATE INDEX IX_ProteinAbundance_SampleId ON skylineprism.ProteinAbundance (SampleId);

-- One differential analysis of a run. Skyline-PRISM keeps only the latest one in the quant directory.
CREATE TABLE skylineprism.Contrast
(
    Id SERIAL NOT NULL,
    AnalysisRunId INT NOT NULL,
    Created TIMESTAMP,
    CreatedBy USERID,
    Modified TIMESTAMP,
    ModifiedBy USERID,

    Name TEXT NOT NULL,
    FeatureLevel VARCHAR(20),
    Design VARCHAR(50),
    TestMethod VARCHAR(50),
    Prior VARCHAR(100),
    Correction VARCHAR(50),
    HitRule TEXT,
    -- Contents of quant_parameters.json.
    Parameters TEXT,
    -- The lines that start with # at the top of differential.csv.
    HeaderLines TEXT,
    TestedCount INT,

    CONSTRAINT PK_Contrast PRIMARY KEY (Id),
    CONSTRAINT FK_Contrast_AnalysisRun FOREIGN KEY (AnalysisRunId) REFERENCES skylineprism.AnalysisRun (Id) ON DELETE CASCADE
);
-- The name Skyline-PRISM gives a contrast does not include the feature level.
CREATE UNIQUE INDEX UQ_Contrast_AnalysisRun_Name_FeatureLevel ON skylineprism.Contrast (AnalysisRunId, Name, COALESCE(FeatureLevel, ''));

-- One row of differential.csv.
CREATE TABLE skylineprism.DifferentialResult
(
    Id SERIAL NOT NULL,
    ContrastId INT NOT NULL,
    FeatureId TEXT NOT NULL,
    Label TEXT,
    Gene TEXT,
    Protein TEXT,
    Accession TEXT,
    Log2Fc DOUBLE PRECISION,
    Fc DOUBLE PRECISION,
    AveExpr DOUBLE PRECISION,
    Statistic DOUBLE PRECISION,
    PValue DOUBLE PRECISION,
    AdjPValue DOUBLE PRECISION,
    MeanA DOUBLE PRECISION,
    MeanB DOUBLE PRECISION,

    CONSTRAINT PK_DifferentialResult PRIMARY KEY (Id),
    CONSTRAINT FK_DifferentialResult_Contrast FOREIGN KEY (ContrastId) REFERENCES skylineprism.Contrast (Id) ON DELETE CASCADE
);
CREATE INDEX IX_DifferentialResult_ContrastId ON skylineprism.DifferentialResult (ContrastId);

-- One cell of differential_values.csv. Value is on the linear scale.
CREATE TABLE skylineprism.SampleValue
(
    Id BIGSERIAL NOT NULL,
    DifferentialResultId INT NOT NULL,
    SampleId INT NOT NULL,
    Value DOUBLE PRECISION,

    CONSTRAINT PK_SampleValue PRIMARY KEY (Id),
    CONSTRAINT FK_SampleValue_DifferentialResult FOREIGN KEY (DifferentialResultId) REFERENCES skylineprism.DifferentialResult (Id) ON DELETE CASCADE,
    CONSTRAINT FK_SampleValue_Sample FOREIGN KEY (SampleId) REFERENCES skylineprism.Sample (Id) ON DELETE CASCADE
);
CREATE INDEX IX_SampleValue_DifferentialResultId ON skylineprism.SampleValue (DifferentialResultId);
CREATE INDEX IX_SampleValue_SampleId ON skylineprism.SampleValue (SampleId);

-- One row of enrichment_terms.csv.
CREATE TABLE skylineprism.EnrichmentTerm
(
    Id SERIAL NOT NULL,
    ContrastId INT NOT NULL,
    -- up, down or pooled. NULL for a file written before Skyline-PRISM added the column.
    Direction VARCHAR(20),
    Source VARCHAR(50),
    TermId VARCHAR(100),
    TermName TEXT,
    PValue DOUBLE PRECISION,
    FoldEnrichment DOUBLE PRECISION,
    IntersectionSize INT,
    Genes TEXT,

    CONSTRAINT PK_EnrichmentTerm PRIMARY KEY (Id),
    CONSTRAINT FK_EnrichmentTerm_Contrast FOREIGN KEY (ContrastId) REFERENCES skylineprism.Contrast (Id) ON DELETE CASCADE
);
CREATE INDEX IX_EnrichmentTerm_ContrastId ON skylineprism.EnrichmentTerm (ContrastId);
