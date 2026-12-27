"""Build the bundled, offline dashboard. Shared styling and optics stay in one template."""
from pathlib import Path

root = Path(__file__).resolve().parent
template = (root / "dashboard-template.html").read_text(encoding="utf-8")
head, remaining = template.split("<script>", 1)
head = head.replace("</style>", """
/* Android owns the status bar and system gesture inset. */
body{background:var(--bg);overflow:hidden}
.gallery{display:block;width:100%;max-width:none;padding:0;margin:0}
.case>h2,.system,.homebar{display:none!important}
.phone{width:100%;height:100vh;height:100dvh;border:0;border-radius:0}
.nav{bottom:9px}
.card-glass{backdrop-filter:var(--refraction,blur(3px)) saturate(115%)}
.glass-list>.card-glass,.subline>.card-glass{backdrop-filter:none}
.nav-pane{backdrop-filter:blur(8px) saturate(125%)}
.nav-lens{backdrop-filter:var(--refraction,blur(4px)) brightness(1.09) saturate(125%)}
.nav-lens{will-change:transform}
button{touch-action:manipulation}
.page{padding-bottom:91px}
.native-feedback{margin:8px 0 12px;color:#cfdbf6;background:#1a2539;border-radius:11px;padding:10px;font-size:13px}
.badge.expired{background:#47232a;color:#ffb4ba}.badge.soon{background:#473720;color:#ffe1a0}
.f-emoji{font-size:23px;box-shadow:none}
button:disabled{opacity:.55}
</style>""")
icons = remaining.split("const base=", 1)[0]
# Real optical displacement on the moving lens and selected server glass. Large
# scrolling surfaces use lightweight static highlights instead of live displacement.
optics = "// Sample the browser" + remaining.split("// Sample the browser", 1)[1].split("function toast", 1)[0]
optics = optics.replace("if(!CSS.supports('backdrop-filter','url(#glass-filter)'))",
    "if(!layer.matches('.nav-lens,.selected>.card-glass')||typeof ResizeObserver==='undefined'||!CSS.supports('backdrop-filter','url(#glass-filter)'))")
optics = optics.replace("const url=canvas.toDataURL();maps.set(key,url);return url;", 
    "const url=canvas.toDataURL();if(maps.size>=12)maps.delete(maps.keys().next().value);maps.set(key,url);return url;")
import_ui = "function toast" + remaining.split("function toast", 1)[1].split("for(const [label,page,connected,ping]", 1)[0]
start = import_ui.index("    if(action==='paste'){")
end = import_ui.index("    openImport(a,action);", start)
import_ui = import_ui[:start] + """    if(action==='paste'){command('clipboard');return}
    if(action==='qr'){closeImport(a);command('qr');return}
""" + import_ui[end:]
import_ui = import_ui.replace("    openImport(a,action);", "    openImport(a,action);\n    if(action==='clipboard')command('clipboard');")
import_ui = import_ui.replace("toast(a,'Импорт данных · демонстрационный режим');", "command('import',value);")
html = (head + "<script>" + icons + (root / "dashboard-content.js").read_text("utf-8") +
        "\n" + optics + import_ui + (root / "dashboard-bridge.js").read_text("utf-8") +
        "\n</script></body></html>")
(root.parent / "res/raw/dashboard.html").write_text(html, encoding="utf-8")
