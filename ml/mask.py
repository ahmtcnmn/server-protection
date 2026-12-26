"""Dışarı (yapay zekâ API'si) gönderilecek isteklerin maskelenmesi (Madde 11 adım 5b).

Gönderilen: metod, maskeli URL, maskeli gövde (ilk 400 karakter), yanıt kodu. IP ve User-Agent HİÇ gönderilmez.
Maskelenen: adı hassas parametrelerin değeri (parola, token, anahtar, oturum, e-posta, telefon, kod...) → şekil özeti
<redacted len=N has=quote,sql,html,path,cmd,crlf> (içerik gitmez; saldırı belirtisi görülür);
kullanıcı adı/isim alanları yalnız sıradan değerse <redacted> (tırnak/parantez/-- içeriyorsa saldırı görülsün diye kalır);
e-posta → <email>; JWT → <jwt>; 24+ karakterlik rastgele dizgi → <token>; 9+ haneli sayı → <num>; IPv4 → <ip>.
Saldırıyı gösteren karakterler (tırnak, parantez, ../, <script>) korunur: etiketleyici saldırıyı görebilmeli.
"""
import json
import re
from urllib.parse import unquote_plus

# Alt dizgi eşleşmesi (new_password, userEmail, x-auth-token) + kısa adlar için tam eşleşme (güvenlik incelemesi, 2026-12-26)
SENSITIVE = re.compile(r"(?i)(pass|pwd|parola|sifre|şifre|token|secret|api_?key|auth|session|jwt|otp|cvv|iban|tckn|"
                       r"mail|phone|telefon|gsm|card|kart)|^(pw|key|sess|sid|code|pin|tel|tc)$")
EMAIL = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
JWT = re.compile(r"eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}")
TOKEN = re.compile(r"(?<![A-Za-z0-9])[A-Za-z0-9_-]{24,}(?![A-Za-z0-9])")
LONGNUM = re.compile(r"(?<!\d)\d{9,}(?!\d)")
IPV4 = re.compile(r"(?<!\d)(?:\d{1,3}\.){3}\d{1,3}(?!\d)")
# Kullanıcı adı / isim alanları: sıradan değer gizlenir; saldırı gibi görünen değer (tırnak, parantez, --) kalır
IDENTITY = re.compile(r"(?i)^(log|login|user|username|uname|usr|name|first_?name|last_?name|ad|soyad|adsoyad|fullname)$")
ATTACKISH = re.compile(r"""['"<>;()=]|--|%27|%22|%3c|%3e|%28|%29""", re.I)


def _scrub(text: str) -> str:
    text = JWT.sub("<jwt>", text)
    text = EMAIL.sub("<email>", text)
    text = IPV4.sub("<ip>", text)
    text = TOKEN.sub("<token>", text)
    return LONGNUM.sub("<num>", text)


FLAGS = [
    ("quote", re.compile(r"""['"`]""")),
    ("sql", re.compile(r"(?i)\b(select|union|insert|update|delete|drop|sleep|benchmark|or|and)\b.*(=|\(|--|#)|--|/\*")),
    ("html", re.compile(r"(?i)<\s*/?\s*[a-z]|javascript:|on[a-z]+\s*=")),
    ("path", re.compile(r"\.\./|\.\.\\")),
    ("cmd", re.compile(r"[;|`]\s*[a-z]|\$\(")),
    ("crlf", re.compile(r"[\r\n]")),
]


def _shape(value: str) -> str:
    """Hassas değerin içeriğini vermeden şekli: uzunluk + saldırı belirtileri (Madde 11: CSIC sınavında parola
    alanındaki saldırılar düz <redacted> yüzünden görülemedi)."""
    v = unquote_plus(value)
    flags = [n for n, rx in FLAGS if rx.search(v)]
    return f"<redacted len={len(v)}" + (f" has={','.join(flags)}" if flags else "") + ">"


FORM = re.compile(r"^[^=&<>\s]+=[^&\r\n]*(?:&[^=&<>\s]+=[^&\r\n]*)*$")
XML_METHOD = re.compile(r"<methodName>\s*([A-Za-z0-9_.:]{1,64})\s*</methodName>")


def _mask_value(name: str, v: str) -> str:
    if SENSITIVE.search(name) or (IDENTITY.match(name) and not ATTACKISH.search(v)):
        return _shape(v)
    return _scrub(unquote_plus(v))  # kodlanmış e-posta/token (ali%40ornek.com) da yakalansın


def _params(qs: str) -> str:
    out = []
    for part in qs.split("&"):
        if "=" in part:
            k, v = part.split("=", 1)
            out.append(f"{_scrub(unquote_plus(k))}={_mask_value(unquote_plus(k), v)}")
        else:
            out.append(_scrub(unquote_plus(part)))
    return "&".join(out)


def _mask_json(o, name=""):
    if isinstance(o, dict):
        # hassas üst anahtar alt değerlere de geçer: {"password": {"value": "x"}}
        return {_scrub(str(k)): _mask_json(v, name if SENSITIVE.search(name) else str(k)) for k, v in o.items()}
    if isinstance(o, list):
        return [_mask_json(v, name) for v in o]
    if o is None or isinstance(o, bool):
        return o
    return _mask_value(name, str(o))


def mask_url(url: str) -> str:
    path, _, qs = (url or "").partition("?")
    return _scrub(unquote_plus(path)) + ("?" + _params(qs) if qs else "")


def _mask_xml(body: str) -> str:
    """XML (XML-RPC, SOAP…): fail-closed. Yalnız methodName (xmlrpc kaba kuvvet tespiti için) kalır, gövdenin tamamı
    şekil özetine döner; etiket adları, nitelikler ve yarım kalmış metin dahil hiçbir değer gitmez (güvenlik incelemesi)."""
    m = XML_METHOD.search(body)
    prefix = f"<methodName>{_scrub(m.group(1))}</methodName> " if m else ""
    return prefix + _shape(body)


def mask_body(body: str) -> str:
    """Form (a=1&b=2), JSON ve multipart ayrı ele alınır; çözülemeyen JSON ve multipart için yalnız şekil gider."""
    if not body:
        return ""
    s = body.lstrip()
    if s[:1] in "{[":
        try:
            return json.dumps(_mask_json(json.loads(s)), ensure_ascii=False)[:400]
        except ValueError:
            return _shape(body)
    if s.startswith("<"):
        return _mask_xml(s)[:400]
    if s.startswith("--") or "content-disposition:" in s.lower() or not FORM.match(s.strip()):
        return _shape(body)  # tanınmayan biçim: kapalı başarısız ol, yalnız şekil gitsin
    return _params(body)[:400]
