# memory.vault

- `ObsidianVault`: on-disk Obsidian vault with `public/`, `groups/<g>/`, `agents/<id>/`; one Markdown file per note with YAML frontmatter and a `## Links` section of wikilinks. Writes are atomic (temp file + move) and serialized per note via striped locks; reads are lock-free.
