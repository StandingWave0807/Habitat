# Habitat for VS Code

Click a CodeLens summary to see the condition, its consequences and any cited lines. Select a statement to open the corresponding line. If the project includes matching source or test references, the same picker lists them by group. Opening a test takes you to its source without running it. Hover over the first line to read the note in place.

## Use

Open a trusted local folder. Install the VSIX with **Extensions → Install from VSIX**. Keep CodeLens enabled. Click the status bar to toggle Habitat, or to inspect pending notes when a count is visible. Use **Habitat: Switch between reference and walkthrough** for an existing alternate reading.

- **Rewrite selection with Codex and explain** sends whole selected lines and the requested change in one turn. Habitat prepares the explanation file before editing. If saving fails, it restores the selection only while the active document still matches the exact replacement and version. Concurrent edits are preserved. Normal VS Code undo affects the source only.
- **Document file or folder** and **Document project** review local coverage and request missing explanations in serial batches. Review the files and maximum number of turns before sending. These actions do not edit source. Cancel to stop subsequent batches.
- An agent that supports VS Code language model tools can call **habitatNotes** immediately after a change. Habitat compares the expected lines with the active editor. This tool saves notes only and does not start another model.
- **Review notes** lists the active file’s unresolved references, changed conditions and claims to check. Select a row to inspect the source. If a previous range is missing, select complete target lines first or preview a proposed range. Only **Link to…** saves the change. This preserves both readings, removes outdated line references and protects the note from automatic replacement. **Undo link** is available until the book changes again.

**Accept current context** is available for a changed condition around an unchanged block. Read the current condition before accepting. This updates the condition record while preserving both readings, the existing citations and the original automatic maintenance setting. The action can be undone while the saved book is unchanged.

`AI ·` marks automatically maintained notes. A warning takes priority when present. Click CodeLens to see up to eight tests linked to the same recorded feature. Opening one checks the source against the recorded block without running the test.

Line numbers identify supporting statements. Habitat does not execute project code to certify an explanation. Conditional checks and counterexamples cover a limited set of Python and Java expressions. Claims about callers, units or indirect effects may still need tests.

A **Review link** hint identifies an implementation that no longer matches its recorded location. The check reads up to four explicitly recorded direct call targets within the trusted workspace, including open unsaved edits. Inferred links and indirect calls are skipped. The original notes stay on disk. A matching citation alone cannot establish correctness.

Generation commands require a local, signed-in Codex CLI. If the executable is not on the user PATH, set **habitat.codexPath** to its absolute path in User Settings. The workstation stores the Codex binding in VS Code workspace state. It is separate from the JetBrains binding. An occupied binding never triggers an automatic replacement thread.

## Data and limits

When a rewrite changes the selected lines, Habitat checks each generated note against the file before the edit. A note fully inside the selection is replaced only when its original code can be located uniquely. This prevents a note about an old exception handler from following unchanged lines into a different branch. Backfill leaves existing notes intact.

Reading is local. Optional line fingerprints can suggest a range during review. A changed surrounding condition can trigger a warning even if the cited line still matches. Earlier books remain readable. Notes and relative evidence live in `.habitat/project.hab`, shared with JetBrains. No source snapshots, prompts or account information are added to this file by generation. The file may include user-imported comments. Review it before sharing. Existing manual notes, imported comments and alternate readings are preserved. Moving a block keeps its note only when its content still matches exactly once. CodeLens cannot reproduce JetBrains multiline block inlays.

Generation sends the confirmed code to the configured Codex provider. Review the file list for sensitive material. Filename exclusions do not detect credentials embedded in ordinary source. Backfill skips unsaved, symlinked, unreadable, oversized and unsupported files. Each project supports 500 notes. Larger sources are divided into bounded excerpts. Unverified claims and invalid citations may be rejected, but local checks cannot establish the truth of arbitrary prose.

Run the offline suite with `node --test --test-concurrency=1 tests/vscode.test.js tests/vscode.reader.test.js` in the repository. Build with `python -B scripts/package_vscode.py`. No npm installation is required.
