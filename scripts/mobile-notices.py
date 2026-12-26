"""Collect locally installed module notices for the native mobile host."""
import json, subprocess
from pathlib import Path
root = Path(__file__).resolve().parent.parent
mods = subprocess.check_output(['go','list','-m','-json','all'],cwd=root/'mobile/host',text=True)
decoder = json.JSONDecoder()
items = []
pos=0
while pos<len(mods):
    if mods[pos].isspace():
        pos+=1
        continue
    mod,pos=decoder.raw_decode(mods,pos)
    if mod.get("Main") or "Dir" not in mod or mod.get("Replace"):continue
    folder=Path(mod["Dir"])
    files=[f for f in folder.iterdir() if f.is_file() and f.name.lower() in {
        'license','license.md','license.txt','copying','notice','notice.txt','license-bsd','license-apache','license-mit'}]
    if not files:continue
    items.append(mod["Path"]+" "+mod.get("Version","")+"\n"+"\n".join(f.read_text(errors="replace") for f in sorted(files)))
(root/'mobile'/'NOTICES.txt').write_text("\n".join(line.rstrip() for line in "\n\n".join(items).splitlines()).rstrip()+"\n")
print(len(items),'modules with bundled notices')
