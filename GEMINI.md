# Rift — Project Agent Rules

## 1. Code Edits — Ponytail (`lite` mode by default)
- For all code changes across this repository, follow the **Ponytail** skill (`.gemini/skills/ponytail/SKILL.md` / `.agents/skills/ponytail/SKILL.md`) in **`lite` mode** by default unless the user explicitly switches level (`/ponytail full`, `/ponytail ultra`, or `normal mode`).
- Make the **minimal necessary diff** that fully solves the task.
- Reuse existing helpers, components, patterns, and conventions in the codebase instead of introducing new abstractions or wrappers.
- Avoid rewriting whole files when targeted edits suffice; never add unrequested features, config knobs, or boilerplate.
- Never cut validation at trust boundaries, error handling that prevents data loss, or security checks.

## 2. Architecture & Large Refactors — Graphify First
- Before making broad architectural changes, multi-file refactors, or tracing unfamiliar call chains, consult the **Graphify** project map first:
  - High-level map & communities: `graphify-out/GRAPH_REPORT.md`
  - Machine-readable graph: `graphify-out/graph.json`
  - Fast CLI lookups (cheaper than scanning files):
    - `python -m graphify query "<question>"`
    - `python -m graphify affected "<symbol>"`
    - `python -m graphify callers "<symbol>"`
    - `python -m graphify def "<symbol>"`
- After significant structural changes, refresh the graph locally via `python -m graphify update .`.
