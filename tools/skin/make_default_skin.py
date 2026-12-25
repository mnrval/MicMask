#!/usr/bin/env python3
"""生成内置默认皮肤 app/src/main/assets/skins/default.mkxs（.mkxs 规范见 docs/skin-spec.md）。

默认皮肤只有 JSON（不带图片 / 字体），所有导入皮肤未指定的样式都回落到这里的 types。
输出固定时间戳、固定顺序，重复运行结果逐字节一致。用法：python3 tools/skin/make_default_skin.py
"""
import json, os, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, 'app/src/main/assets/skins/default.mkxs')

ACCENT = '#3482FF'
manifest = {
    "format": 1, "id": "micmask.default", "name": "MicMask", "version": "1.1.1", "author": "MicMask",
    "layouts": {"compact": "layout/compact.json", "rack": "layout/rack.json"},
    "maxFps": 30, "styles": "layout/styles.json",
}
styles = {
    "types": {
        "background": {"color": "#1C1C1EE6", "radius": 14, "stroke": {"width": 1, "color": "#FFFFFF1A"}},
        "knob": {"trackColor": "#FFFFFF26", "fillColor": ACCENT, "thumbColor": "#FFFFFF", "trackWidth": 4, "thumbSize": 6,
                 "textColor": "#FFFFFFDD", "fontSize": 11, "knobAngle": [-135, 135], "anim": 120, "hitbox": [4, 4, 4, 4]},
        "slider": {"trackColor": "#FFFFFF26", "fillColor": ACCENT, "thumbColor": "#FFFFFF", "trackWidth": 4, "thumbSize": 14,
                   "radius": 2, "textColor": "#FFFFFFCC", "fontSize": 11, "anim": 80},
        "button": {"color": "#FFFFFF1F", "radius": 8, "textColor": "#FFFFFF", "fontSize": 13, "align": "center", "anim": 120},
        "toggle": {"trackColor": "#FFFFFF33", "fillColor": ACCENT, "thumbColor": "#FFFFFF", "radius": 13, "textColor": "#FFFFFF", "fontSize": 12, "anim": 160},
        "meter": {"trackColor": "#FFFFFF1A", "fillColor": "#34C759", "tickColor": "#FFFFFF33", "tickCount": 6, "radius": 3, "anim": 60},
        "xy": {"color": "#FFFFFF14", "radius": 10, "thumbColor": ACCENT, "thumbSize": 18, "tickColor": "#FFFFFF1F", "tickCount": 4},
        "label": {"textColor": "#FFFFFFCC", "fontSize": 12, "align": "left"},
        "image": {},
        "list": {"textColor": "#FFFFFFDD", "fontSize": 12, "trackColor": "#FFFFFF26", "fillColor": ACCENT, "thumbColor": "#FFFFFF",
                 "trackWidth": 3, "thumbSize": 12},
    },
    "classes": {
        "title": {"textColor": "#FFFFFF", "fontSize": 14, "fontWeight": 700},
        "dim": {"textColor": "#FFFFFF80", "fontSize": 10, "align": "center"},
        "icon": {"color": "#FFFFFF14", "fontSize": 15, "radius": 13, "iconColor": "#FFFFFFE6"},
        "power": {"radius": 17, "trackColor": "#FFFFFF26", "fillColor": ACCENT, "iconColor": "#FFFFFF", "anim": 160},
        "rowTitle": {"textColor": "#FFFFFF", "fontSize": 13, "fontWeight": 700, "color": "#FFFFFF0F", "radius": 6, "marquee": True, "marqueeSpeed": 30},
        "rowLabel": {"textColor": "#FFFFFFB3", "fontSize": 12},
        "rowSlider": {"trackColor": "#FFFFFF26", "fillColor": ACCENT, "thumbColor": "#FFFFFF", "trackWidth": 3, "thumbSize": 12, "textColor": "#FFFFFFCC", "fontSize": 11},
        "rowToggle": {"trackColor": "#FFFFFF33", "fillColor": ACCENT, "thumbColor": "#FFFFFF", "radius": 10},
    },
}
W = 300
# 图标全部是 SkinView 内置矢量（text 写图标名，见 skin-spec「内置图标」）：左上角锁头（锁定 / 解锁两态），右上角菜单 + 最小化，右下角电源键（总开关）
compact = {
    "size": [W, 168],
    "background": {},
    "controls": [
        {"id": "lock", "type": "button", "rect": [8, 8, 26, 26], "text": "@lock", "class": "icon", "bind": {"action": "mixer.lock"}},
        {"id": "prev", "type": "button", "rect": [40, 8, 26, 26], "text": "@prev", "class": "icon", "bind": {"action": "kx.prev"}},
        {"id": "name", "type": "label", "rect": [70, 8, 136, 26], "class": "title", "bind": {"value": "rack.name"}, "style": {"align": "center", "marquee": True}},
        {"id": "next", "type": "button", "rect": [210, 8, 26, 26], "text": "@next", "class": "icon", "bind": {"action": "kx.next"}},
        {"id": "rack", "type": "button", "rect": [240, 8, 26, 26], "text": "@menu", "class": "icon", "bind": {"action": "mixer.rack"}},
        {"id": "hide", "type": "button", "rect": [270, 8, 26, 26], "text": "@collapse", "class": "icon", "bind": {"action": "mixer.collapse"}},
    ] + [
        c for i in range(4) for c in (
            {"id": f"k{i}", "type": "knob", "rect": [12 + i * 66, 46, 56, 56], "bind": {"param": f"kx:main={i}"}},
            {"id": f"n{i}", "type": "label", "rect": [6 + i * 66, 104, 68, 16], "class": "dim", "bind": {"param": f"kx:main={i}", "value": "param.name"}},
        )
    ] + [
        {"id": "vu", "type": "meter", "rect": [282, 46, 8, 70], "bind": {"meter": "out"}},
        {"id": "state", "type": "label", "rect": [12, 130, 236, 26], "class": "dim", "bind": {"value": "kx.state"}, "style": {"align": "left", "marquee": True}},
        {"id": "master", "type": "toggle", "rect": [256, 124, 36, 36], "text": "@power", "class": "power", "bind": {"action": "kx.on"}},
    ],
}
rack = {
    "size": [320, 440],
    "background": {},
    "controls": [
        {"id": "lock", "type": "button", "rect": [8, 8, 26, 26], "text": "@lock", "class": "icon", "bind": {"action": "mixer.lock"}},
        {"id": "name", "type": "label", "rect": [40, 8, 206, 26], "class": "title", "bind": {"value": "rack.name"}, "style": {"marquee": True}},
        {"id": "back", "type": "button", "rect": [254, 8, 26, 26], "text": "@back", "class": "icon", "bind": {"action": "mixer.rack"}},
        {"id": "hide", "type": "button", "rect": [286, 8, 26, 26], "text": "@collapse", "class": "icon", "bind": {"action": "mixer.collapse"}},
        {"id": "state", "type": "label", "rect": [12, 398, 252, 30], "class": "dim", "bind": {"value": "kx.state"}, "style": {"align": "left", "marquee": True}},
        {"id": "master", "type": "toggle", "rect": [274, 396, 36, 36], "text": "@power", "class": "power", "bind": {"action": "kx.on"}},
    ],
    "list": {"rect": [8, 40, 304, 350], "rowHeight": 40, "title": "rowTitle", "slider": "rowSlider", "toggle": "rowToggle", "label": "rowLabel"},
}

files = [
    ('manifest.json', manifest), ('layout/styles.json', styles), ('layout/compact.json', compact), ('layout/rack.json', rack),
]
os.makedirs(os.path.dirname(OUT), exist_ok=True)
with zipfile.ZipFile(OUT, 'w', zipfile.ZIP_DEFLATED) as z:
    for name, obj in files:
        zi = zipfile.ZipInfo(name, date_time=(2026, 12, 21, 0, 0, 0))
        zi.compress_type = zipfile.ZIP_DEFLATED
        zi.external_attr = 0o644 << 16
        z.writestr(zi, json.dumps(obj, ensure_ascii=False, indent=1) + '\n')
print(OUT, os.path.getsize(OUT))
