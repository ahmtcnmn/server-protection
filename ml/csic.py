"""CSIC 2010 dosyalarını (metod, URL, gövde) olarak okur (Madde 11).

Dosya biçimi: her istek bir istek satırı ("GET http://localhost:8080/yol?sorgu HTTP/1.1"), başlıklar, boş satır ve
POST'ta tek satırlık gövde. URL'den host atılır (access log'daki gibi yalnız yol + sorgu). Latin-1 okunur: dosyadaki
%F3 gibi kodlar zaten metin, ham baytlar Latin-1'de kayıpsız.
"""
from pathlib import Path

HOST = "http://localhost:8080"
METHODS = ("GET", "POST", "PUT", "DELETE", "HEAD", "OPTIONS", "PATCH")


def read(path):
    """[(method, url, body)] — body yoksa ''."""
    out = []
    method = url = None
    in_headers = False
    body = ""
    for line in Path(path).read_text(encoding="latin-1").splitlines():
        parts = line.split(" ")
        if len(parts) >= 3 and parts[0] in METHODS and parts[-1].startswith("HTTP/"):
            if method is not None:
                out.append((method, url, body))
            method = parts[0]
            url = " ".join(parts[1:-1])
            if url.startswith(HOST):
                url = url[len(HOST):] or "/"
            in_headers, body = True, ""
            continue
        if method is None:
            continue
        if in_headers:
            if line == "":
                in_headers = False
            continue
        if line and not body:
            body = line
    if method is not None:
        out.append((method, url, body))
    return out
