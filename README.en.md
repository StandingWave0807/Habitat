# Habitat

[中文](README.md) · [VS Code](vscode/README.md) · [Download 2.13.1](https://github.com/StandingWave0807/Habitat/releases/tag/v2.13.1) · [Test report in Chinese](docs/Checks-2.13.1.md)

**See what a change would affect, right above the code.** Habitat connects maintenance notes to source lines, related files and tests in IntelliJ IDEA, PyCharm and VS Code.

Could [`cached is not None`](example-luma/images/loader.py#L12-L15) become `if cached`? An empty byte string is a valid cache hit. A truth check would download it again. The [regression test](example-luma/test_loader.py#L61-L67) checks that the network is never called.

<picture>
  <source media="(prefers-color-scheme: light)" srcset="docs/evidence/2.13.1/en/reader-light-840.png">
  <img src="docs/evidence/2.13.1/en/reader-dark-840.png" width="840" alt="Three compact maintenance notes aligned with the Luma cache code">
</picture>

*Headless rendering of the JetBrains note layer with the English [Luma](example-luma/) fixture. The test harness draws the surrounding code. [See the expanded references and tests](docs/evidence/2.13.1/en/expanded-dark-840.png).*

## Read, write and review

- **Read locally.** Open a project containing `.habitat/project.hab`. In JetBrains, click a summary with a chevron to reveal the cited lines. Select one to visit its source. Open a linked test to inspect it. No account is needed for reading.
- **Write with Codex.** Rewrite a selection and generate its notes in one turn, or fill gaps in an existing file, folder or project. Review the scope before sending. Model requests can incur usage charges. External edits never trigger model requests automatically.
- **Maintain the notes.** Habitat can follow a unique, unchanged block within its file. Use **Review notes** when the context changes or the source no longer matches. A matching citation alone cannot establish that a claim is true.

## Install 2.13.1

| Platform | Install from disk | Show or hide notes |
| --- | --- | --- |
| IntelliJ IDEA / PyCharm 2026.2 (262.*) | Settings → Plugins → gear → Install Plugin from Disk. Choose the [English JAR](https://github.com/StandingWave0807/Habitat/releases/download/v2.13.1/Habitat-2.13.1-English.jar) or [Chinese JAR](https://github.com/StandingWave0807/Habitat/releases/download/v2.13.1/Habitat-2.13.1.jar). | Tools → Habitat → Show code explanations |
| VS Code ^1.100.0 | Extensions → Install from VSIX. Select the [VSIX](https://github.com/StandingWave0807/Habitat/releases/download/v2.13.1/Habitat-2.13.1.vsix). | Command Palette → Habitat → Toggle code explanations |

Extract the [English Luma sample](https://github.com/StandingWave0807/Habitat/releases/download/v2.13.1/Habitat-2.13.1-Luma-English.zip). Open the **Luma** folder as a project and look at lines 10, 12 and 17 of `images/loader.py`. The toggle applies to the current project or workspace. Hiding notes preserves their contents.

**Upgrading from 2.8.0** · The sidebar and project graph window have been retired. Right-click a selection in JetBrains or open the Command Palette in VS Code. CLion, Rider and WebStorm passed plugin discovery and SDK checks. We could not verify their menus in the isolated installations.

JetBrains supports [questions at the selection](docs/evidence/2.13.1/question-en-light-428.png), multiline inlays and conversion between notes and source comments. Open **Settings → Tools → Habitat** to choose the reading style or sign in to Codex. [VS Code](vscode/README.md) uses CodeLens, hover and Quick Pick. Both adapters share the note file. They keep their own connection settings.

### Offline build on Windows

Use PowerShell 7.4 or later, Python 3, Node.js and a JDK with `jar.exe` on PATH. Both JetBrains IDEs must be installed under `%LOCALAPPDATA%\Programs` with their bundled Java compilers. From the repository root run the following commands.

```powershell
./test.ps1 -WithMap
./build.ps1
./tests/CheckClaims.ps1 -Details
python -B example-luma/test_loader.py
python -B scripts/luma_english.py
```

Install `build/Habitat-English.jar` or `build/Habitat-2.13.1.vsix`. Extract `build/Luma-English.zip` and open its Luma folder to try the English sample. These checks do not start an IDE or a live model session. [Release checksums](https://github.com/StandingWave0807/Habitat/releases/download/v2.13.1/SHA256SUMS.txt)
