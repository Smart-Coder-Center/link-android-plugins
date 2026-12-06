# Smart Phonetic Normalizer

The standalone `phonetic.normalizer.fa` package is an independent data plugin used by Read Text before Persian Piper synthesis.

- Plugin ID: `phonetic.normalizer.fa`
- Version: `0.3.3`
- Package type: `data`
- Read Text dependency: `tts.mana.piper.fa` version `1.0.5` requires this plugin.
- Dictionary: `dictionary.json`

The plugin contains Persian phonetic mappings for English words, acronyms, URLs, symbols, emoji and numeric speech normalization. It does not contain a TTS engine or executable runtime. Read Text remains a separate plugin and consumes this dictionary through Link's plugin dependency system.
