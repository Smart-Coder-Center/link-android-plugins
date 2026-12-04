# Smart Phonetic Normalizer Lab

Experimental Persian phonetic data package for Link AI Assistant.

## Scope
- Converts English words to Persian-script sound approximations.
- Expands acronyms as Persian letter names.
- Converts numeric values, versions, identifiers and times into Persian words.
- Does not translate meaning.
- Does not invoke, initialize or modify any TTS engine.

## Package contract
- Plugin ID: \`phonetic.normalizer.fa\`
- Kind: \`phonetic-normalizer\`
- Package type: data-only
- Dictionary payload: \`dictionary.json\`
- Executable normalizer and Lab UI remain in the signed Link Android application.

The dictionary is an experimental starter lexicon. Unknown English words use deterministic grapheme rules and are marked as fallback conversions in the Lab so they can be reviewed and corrected.

## Publishing
Do not add this package to the public catalog manually. The universal plugin publisher must create the immutable archive, calculate its exact size and SHA-256, and update the catalog. No archive URL or checksum is assigned in source.
