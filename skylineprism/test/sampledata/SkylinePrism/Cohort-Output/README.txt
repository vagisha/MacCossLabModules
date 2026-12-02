Skyline-PRISM 26.33.0 output for the skylineprism tests.

Made from the anonymized "cohort" test fixture of https://github.com/maccoss/skyline-prism (MIT license) at tag
dotnet-v26.33.0. The Condition and Week columns of sample_metadata.csv are synthetic. They were added so that
there is something to compare, and neither contrast has a significant result.

Skyline-PRISM keeps one contrast at a time in a "quant" directory. A test copies one of the two quant-*
directories to Cohort-Output/quant before it imports.

- quant-Treated-vs-Control is a two-group contrast. It has differential_values.csv
- quant-trend-over-Week is a trend. Skyline-PRISM writes no differential_values.csv for a trend and leaves the
  earlier one in place

corrected_proteins.parquet is the protein matrix as Skyline-PRISM wrote it, 51 protein groups by 192 samples.

The host and the paths in parameters.json and quant_parameters.json were replaced with placeholders.
