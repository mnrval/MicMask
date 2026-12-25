#!/usr/bin/env python3
"""从 Beacon 后台拉一次赞赏墙（赞助者 + 手动贡献者 + GitHub 贡献者 + 档位），存成 sponsors/wall.json 快照。

用途：后台（Cloudflare Workers）当天额度用完后，App / 电脑版 / 官网读这份快照兜底。
由 .github/workflows/sponsors.yml 在 UTC 00:05（北京 08:05，CF 额度 UTC 0 点重置后）跑。

环境变量：BEACON_URL、BEACON_APP_ID、BEACON_KEY（与 build.yml 打包用的是同一组 Secrets，只放 GitHub Actions Secrets，绝不进仓库）
         OUT（默认 sponsors/wall.json）、ALLOW_EMPTY（1=允许后台返回空名单覆盖旧快照）
退出码：0 = 成功（内容变了就写文件，没变不动文件）；1 = 拉取失败或内容不合格（不动旧快照）。
只用标准库。自测：python3 tools/beacon_wall_snapshot.py --selftest
"""
import json, os, re, sys, time, urllib.request

FORMAT = 2
# 白名单字段：后台以后加了新字段也不会被直接写进公开仓库
SPONSOR_KEYS = ("kind", "name", "avatar", "remark", "tier", "amount", "since", "last", "expire")
CONTRIB_KEYS = ("login", "name", "avatar_url", "html_url", "contributions", "remark")
PLAN_KEYS = ("id", "title", "price", "desc")
# 留言里的设备 ID（赞助者用来隐藏推荐位）不公开（同 tools/afdian_sponsors.py）
DEVICE_ID = re.compile(r"(设备\s*ID[:：]?\s*)?[A-Za-z0-9_-]{22,64}")
# 隐私信息一律不进公开快照（用户 12-24）：qq 字段不写；留言里的邮箱、手机号、QQ/微信号、6 位以上数字串去掉
PRIVATE = [
    re.compile(r"[\w.+-]+@[\w-]+(\.[\w-]+)+"),
    re.compile(r"(?i)(qq|q群|群号?|微信|vx|wx|v信|电话|手机|tel)\s*[:：号]?\s*[A-Za-z0-9_-]{5,}"),
    re.compile(r"\d{6,}"),
]
STAMP_KEYS = ("generated", "generated_at")


def clean_remark(s):
    s = DEVICE_ID.sub("", str(s or ""))
    for rx in PRIVATE:
        s = rx.sub("", s)
    s = s.strip(" ,，;；:：\n")
    return s[:60]


def pick(o, keys):
    return {k: o[k] for k in keys if k in o and o[k] is not None}


def sanitize(raw):
    """后台 /v1/<app>/sponsors 的返回 → 快照数据（不含生成时间）。格式不对抛 ValueError。"""
    if not isinstance(raw, dict):
        raise ValueError("不是 JSON 对象")
    sp = raw.get("sponsors")
    if not isinstance(sp, list):
        raise ValueError("缺少 sponsors 数组")
    out_sp = []
    for o in sp:
        if not isinstance(o, dict) or not str(o.get("name") or "").strip():
            continue
        r = pick(o, SPONSOR_KEYS)
        if "remark" in r:
            r["remark"] = clean_remark(r["remark"])
            if not r["remark"]:
                del r["remark"]
        out_sp.append(r)
    out_ct = [pick(o, CONTRIB_KEYS) for o in (raw.get("contributors") or []) if isinstance(o, dict) and (o.get("login") or o.get("name"))]
    out_pl = [pick(o, PLAN_KEYS) for o in (raw.get("plans") or []) if isinstance(o, dict) and o.get("id")]
    n_sp = [o for o in out_sp if o.get("kind", "sponsor") != "contributor"]
    return {
        "format": FORMAT,
        "source": "beacon",
        "updated": int(raw.get("updated") or 0),
        "count": int(raw.get("count") or len(n_sp)),
        "total": float(raw.get("total") or 0),
        "plans": out_pl,
        "sponsors": out_sp,
        "contributors": out_ct,
    }


def body(d):
    """比较用：去掉生成时间后的规范化文本"""
    return json.dumps({k: v for k, v in d.items() if k not in STAMP_KEYS}, ensure_ascii=False, sort_keys=True)


def decide(old, new, allow_empty=False):
    """返回 (要不要写文件, 原因)。old 为旧快照（dict 或 None）。"""
    if old is not None and body(old) == body(new):
        return False, "内容没变"
    if not allow_empty and old is not None and len(old.get("sponsors") or []) > 0 and len(new["sponsors"]) == 0:
        return False, "后台返回空名单而旧快照不空，疑似后台异常，保留旧快照"
    return True, "内容有变化" if old is not None else "首次生成"


def stamp(d, now):
    d = dict(d)
    d["generated"] = int(now)
    d["generated_at"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(now))
    return d


def fetch(url, app, key, tries=3, wait=20):
    req = urllib.request.Request(f"{url.rstrip('/')}/v1/{app}/sponsors",
                                 headers={"Accept": "application/json", "User-Agent": "MicMask-wall-snapshot", **({"X-Client-Key": key} if key else {})})
    last = None
    for i in range(tries):
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                if r.status != 200:
                    raise RuntimeError(f"HTTP {r.status}")
                return json.loads(r.read().decode("utf-8"))
        except Exception as e:  # 额度超限时 CF 返回 429 / 1027 网页，这里一律算失败
            last = e
            if i < tries - 1:
                time.sleep(wait)
    # 只写异常类名和状态，不写地址
    raise RuntimeError(f"拉取失败：{type(last).__name__} {getattr(last, 'code', '')}".strip())


def main():
    url, app, key = os.environ.get("BEACON_URL", ""), os.environ.get("BEACON_APP_ID", ""), os.environ.get("BEACON_KEY", "")
    out = os.environ.get("OUT", "sponsors/wall.json")
    if not url or not app:
        print("没有配置 BEACON_URL / BEACON_APP_ID，跳过（不动旧快照）")
        return 1
    try:
        new = sanitize(fetch(url, app, key))
    except Exception as e:
        print(f"::warning::赞赏墙快照：{e}，保留旧快照")
        return 1
    old = None
    if os.path.exists(out):
        try:
            old = json.load(open(out, encoding="utf-8"))
        except Exception:
            old = None
    write, why = decide(old, new, allow_empty=os.environ.get("ALLOW_EMPTY") == "1")
    print(f"赞赏墙快照：赞助 {len(new['sponsors'])} 条、GitHub 贡献者 {len(new['contributors'])} 位、档位 {len(new['plans'])} 个；{why}")
    if not write:
        return 0 if why == "内容没变" else 1
    os.makedirs(os.path.dirname(out) or ".", exist_ok=True)
    with open(out, "w", encoding="utf-8") as f:
        json.dump(stamp(new, time.time()), f, ensure_ascii=False, indent=1)
        f.write("\n")
    return 0


def selftest():
    raw = {"updated": 100, "count": 1, "total": 5.0,
           "plans": [{"id": "p1", "title": "1 月", "price": "5", "desc": "", "secret": "x"}, {"title": "无 id"}],
           "sponsors": [{"kind": "sponsor", "name": "甲", "avatar": "https://a", "qq": "12345678", "remark": "加油 设备ID: abcdefghijklmnopqrstuvwxyz012345", "amount": 5, "since": 1, "last": 2, "expire": 3, "token": "t"},
                        {"kind": "contributor", "name": "乙", "remark": ""}, {"name": "  "}],
           "contributors": [{"login": "bob", "name": "", "avatar_url": "https://b", "html_url": "https://gh/bob", "contributions": 3, "email": "x@y"}]}
    d = sanitize(raw)
    assert [s["name"] for s in d["sponsors"]] == ["甲", "乙"], d
    assert "qq" not in d["sponsors"][0] and "token" not in d["sponsors"][0]
    assert d["sponsors"][0]["remark"] == "加油", d["sponsors"][0]
    assert "remark" not in d["sponsors"][1]
    assert d["contributors"] == [{"login": "bob", "name": "", "avatar_url": "https://b", "html_url": "https://gh/bob", "contributions": 3}]
    assert d["plans"] == [{"id": "p1", "title": "1 月", "price": "5", "desc": ""}]
    for rm in ("加油 qq:12345678", "加油 a@b.com", "加油 13800138000", "加油 微信 abc_123"):
        r2 = dict(raw, sponsors=[dict(raw["sponsors"][0], remark=rm)])
        assert sanitize(r2)["sponsors"][0]["remark"] == "加油", (rm, sanitize(r2)["sponsors"][0])
    for bad in ([], {"sponsors": None}, {"x": 1}):
        try:
            sanitize(bad); raise AssertionError("应当拒绝 %r" % (bad,))
        except ValueError:
            pass
    s1 = stamp(d, 1798070700)
    assert s1["generated"] == 1798070700 and s1["generated_at"] == "2026-12-24T00:05:00Z", s1["generated_at"]
    # 生成时间不同、内容相同 = 不提交
    assert decide(stamp(d, 1), d) == (False, "内容没变")
    assert decide(None, d)[0] is True
    d2 = dict(d, total=10.0)
    assert decide(s1, d2) == (True, "内容有变化")
    empty = dict(d, sponsors=[])
    assert decide(s1, empty)[0] is False
    assert decide(s1, empty, allow_empty=True)[0] is True
    print("selftest ok")


if __name__ == "__main__":
    if "--selftest" in sys.argv:
        selftest()
    else:
        sys.exit(main())
