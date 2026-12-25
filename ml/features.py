"""HTTP isteği feature'ları (Madde 11). Java karşılığı: engine/.../ml/HttpFeatures.java — İKİSİ BİREBİR AYNI OLMALI.

Değişiklik yapılırsa: önce burayı ve Java'yı birlikte değiştir, sonra `make_golden.py` ile altın dosyayı yeniden üret;
engine'deki HttpFeaturesTest iki tarafın aynı sayıları verdiğini doğrular. FEATURE_VERSION model dosyasına yazılır,
farklı sürümle eğitilmiş model reddedilir.

Aynılık için URL karakter olarak değil BAYT olarak işlenir: ham URL UTF-8 baytlarına çevrilir, %XX → bayt, + → boşluk,
geçersiz % olduğu gibi kalır. Bütün sayımlar bayt değerleri üzerinden yapılır (Java ve Python bozuk UTF-8'i farklı
karaktere çevirebilir; baytlarda bu belirsizlik yok).
"""
import math

FEATURE_VERSION = 1

FEATURES = [
    "url_len",           # çözülmüş tam URL bayt uzunluğu
    "path_len",          # çözülmüş yol uzunluğu
    "query_len",         # çözülmüş sorgu uzunluğu (? sonrası; yoksa 0)
    "param_count",       # sorgudaki boş olmayan & parçası sayısı
    "max_param_len",     # en uzun parametre değeri (çözülmüş, = sonrası)
    "path_depth",        # yoldaki boş olmayan / parçası sayısı
    "digit_ratio",       # rakam / uzunluk
    "letter_ratio",      # ASCII harf / uzunluk
    "upper_ratio",       # büyük harf / harf (harf yoksa 0)
    "special_ratio",     # harf ve rakam dışı / uzunluk
    "quote_count",       # ' ve "
    "angle_count",       # < ve >
    "paren_semi_count",  # ( ) ;
    "pct_raw_count",     # ham URL'de % sayısı (kodlama yoğunluğu)
    "comment_count",     # "--" + "#" + "/*" (çakışmasız sayım)
    "space_count",       # çözülmüş boşluk (+ dahil)
    "entropy",           # çözülmüş baytların Shannon entropisi (bit)
    "nonprint_count",    # 0x20 altı ve 0x80 üstü baytlar
    "method_class",      # GET 0, POST 1, HEAD 2, diğer 3
    "ext_class",         # uzantı yok 0, statik 1, betik 2, diğer 3
]

STATIC_EXT = {"css", "js", "mjs", "map", "png", "jpg", "jpeg", "gif", "svg", "webp", "avif", "ico",
              "woff", "woff2", "ttf", "eot"}
SCRIPT_EXT = {"php", "jsp", "asp", "aspx", "cgi", "pl", "py", "do", "action"}

_HEX = b"0123456789abcdefABCDEF"


def decode(raw: bytes) -> bytes:
    out = bytearray()
    i, n = 0, len(raw)
    while i < n:
        b = raw[i]
        if b == 0x25 and i + 2 < n and raw[i + 1] in _HEX and raw[i + 2] in _HEX:
            out.append(int(raw[i + 1:i + 3], 16))
            i += 3
            continue
        out.append(0x20 if b == 0x2B else b)
        i += 1
    return bytes(out)


def _count_nonoverlap(data: bytes, sub: bytes) -> int:
    return data.count(sub)  # bytes.count çakışmasız sayar; Java tarafı aynı yöntemi uygular


def request(url: str, body: str) -> str:
    """Modelin girdisi: gövde varsa sorgu kısmına eklenir (POST parametreleri de görülsün). Java: HttpFeatures.request."""
    url = url or ""
    if not body or body == "-":
        return url
    return url + ("&" if "?" in url else "?") + body


def features(method: str, url: str) -> list:
    raw = (url or "").encode("utf-8")
    q = raw.find(b"?")
    path_raw, query_raw = (raw, b"") if q < 0 else (raw[:q], raw[q + 1:])
    d = decode(raw)
    path = decode(path_raw)
    query = decode(query_raw)

    params = [p for p in query_raw.split(b"&") if p]
    max_param = 0
    for p in params:
        e = p.find(b"=")
        v = b"" if e < 0 else p[e + 1:]
        max_param = max(max_param, len(decode(v)))

    n = len(d)
    digits = sum(1 for b in d if 0x30 <= b <= 0x39)
    uppers = sum(1 for b in d if 0x41 <= b <= 0x5A)
    letters = uppers + sum(1 for b in d if 0x61 <= b <= 0x7A)

    entropy = 0.0
    if n:
        counts = [0] * 256
        for b in d:
            counts[b] += 1
        for c in counts:
            if c:
                p = c / n
                entropy -= p * (math.log(p) / math.log(2))

    m = (method or "").upper()
    method_class = {"GET": 0, "POST": 1, "HEAD": 2}.get(m, 3)

    last = path.rsplit(b"/", 1)[-1]
    dot = last.rfind(b".")
    if dot < 0:
        ext_class = 0
    else:
        ext = last[dot + 1:].lower().decode("latin-1")
        ext_class = 1 if ext in STATIC_EXT else 2 if ext in SCRIPT_EXT else 3

    return [
        float(n), float(len(path)), float(len(query)), float(len(params)), float(max_param),
        float(sum(1 for s in path.split(b"/") if s)),
        digits / n if n else 0.0, letters / n if n else 0.0,
        uppers / letters if letters else 0.0, (n - digits - letters) / n if n else 0.0,
        float(d.count(b"'") + d.count(b'"')), float(d.count(b"<") + d.count(b">")),
        float(d.count(b"(") + d.count(b")") + d.count(b";")), float(raw.count(b"%")),
        float(_count_nonoverlap(d, b"--") + d.count(b"#") + _count_nonoverlap(d, b"/*")),
        float(d.count(b" ")), entropy,
        float(sum(1 for b in d if b < 0x20 or b >= 0x80)),
        float(method_class), float(ext_class),
    ]
