# Smart Phonetic Normalizer

The standalone `phonetic.normalizer.fa` package has been retired.

Its executable normalization engine, Persian dictionary, URL/symbol rules, and per-unit synthesis padding are now shipped together inside the signed **Read Text** plugin:

- Plugin ID: `tts.mana.piper.fa`
- Runtime entry: `eu.siacs.link.plugins.readtext.ReadTextPlugin`
- Publisher source: `tools/read_text-runtime-src/`
- Runtime builder: `tools/build_read_text_runtime.sh`

Do not recreate a separate catalog entry or dependency for the normalizer. Piper must receive text prepared by the Read Text plugin before synthesis.
