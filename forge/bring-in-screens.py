"""Copies FileForge's own screens. EverKit supplies the frame around them: its theme, menu, search and way back. Usage: bring-in-screens.py <folder of the FileForge source>"""
import pathlib, sys
app = pathlib.Path(sys.argv[1]) / "app/src/main/kotlin"
out = pathlib.Path(__file__).parent / "ui/src/main/kotlin"
def put(name, text): (out / name).write_text(text.replace("FileForge", "EverKit"), encoding="utf-8", newline="\n")
def once(s, a, b):
    assert s.count(a) == 1, (a, s.count(a))
    return s.replace(a, b)
put("Pickers.kt", (app / "Pickers.kt").read_text(encoding="utf-8")); put("Scan.kt", (app / "Scan.kt").read_text(encoding="utf-8"))
s = (app / "Ui.kt").read_text(encoding="utf-8")
# FileForge's colours, menu and front page go; Frame.kt has what replaces them.
s = s[:s.index("private val Dark = ")] + s[s.index("@Composable fun Heading("):]
s = s[:s.index("@Composable private fun Home(")] + s[s.index("@Composable private fun MatchScreen("):]
s = once(s, "@Composable private fun MatchScreen(", "@Composable fun MatchScreen(")
s = once(s, "@Composable private fun ToolScreen(s: Screen.Tool, queued: () -> Unit) {\n    val t = s.spec;", "@Composable fun ToolScreen(s: Open, queued: () -> Unit) {\n    val t = s.spec;")
s = once(s, "@Composable private fun JobScreen(jobs: List<JobRow>, snack: SnackbarHostState) {", "@Composable fun JobScreen(jobs: List<JobRow>, snack: SnackbarHostState, keep: (List<Uri>) -> Unit) {")
s = once(s, "@Composable private fun MoreScreen(", "@Composable fun MoreScreen(")
s = once(s, 'launch(Intent.createChooser(i, null)) }) { Text("Share") } }', 'launch(Intent.createChooser(i, null)) }) { Text("Share") }; OutlinedButton({ keep(u) }) { Text("Keep in vault") } }')
# EverKit's own title bar already names the page.
for a in ['item { Heading(t.name, t.description) }', 'item { Heading("Engines", "The parts that do the work, and where results go") }']: s = once(s, a, 'item { Text(%s, Modifier.padding(top = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant) }' % ('t.description' if 't.desc' in a else '"The parts that do the work, and where results go."'))
s = once(s, 'Box(Modifier.weight(1f)) { Heading("Jobs") }', 'Spacer(Modifier.weight(1f))')
i = s.index("        item { val net = "); s = s[:i] + "    }\n}" + s[s.index("\n}\n", i) + 2:]
s = s.replace("needsNotificationPermission", "(android.os.Build.VERSION.SDK_INT >= 33)")
s = once(s, "MaterialTheme.colorScheme.onSecondaryContainer, 11.sp,", "MaterialTheme.colorScheme.onSecondaryContainer, fontSize = 11.sp,") # newer Compose has another setting before it
put("Ui.kt", s)
