"""HTTP access to authors.curseforge.com with the session of the signed-in Chrome profile.

The session cookies are decrypted in memory and sent only to authors.curseforge.com. No code
here may print, log, store, or raise an error that contains a cookie or key.
"""

from __future__ import annotations

import _hashlib
import ctypes
import hashlib
import json
import sqlite3
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path
from typing import Any

AUTHOR_ORIGIN = "https://authors.curseforge.com"
AUTHOR_HOST = "authors.curseforge.com"
COOKIE_HOSTS = (AUTHOR_HOST, "." + AUTHOR_HOST, ".curseforge.com")
CHROME_PROFILE = Path.home() / ".config/google-chrome/Default"
USER_AGENT = "brainage04-curseforge-sync"
REQUEST_TIMEOUT_SECONDS = 60

# Chrome's Linux cookie encryption: components/os_crypt/sync/os_crypt_linux.cc (key and IV) and
# net/extras/sqlite/sqlite_persistent_cookie_store.cc (host digest, from database version 24).
KEY_SALT = b"saltysalt"
KEY_ITERATIONS = 1
KEY_BYTES = 16
IV = b" " * 16
KEYRING_PREFIX = b"v11"
HOST_DIGEST_VERSION = 24
CHROME_EPOCH_OFFSET_SECONDS = 11_644_473_600


class SyncError(Exception):
    """A user-facing CurseForge sync failure."""


class SignedOutError(SyncError):
    """Chrome has no working authors.curseforge.com session."""


def signed_out(reason: str) -> SignedOutError:
    return SignedOutError(f"Not signed in to CurseForge: {reason}. Sign in at {AUTHOR_ORIGIN} in Chrome and rerun.")


def _wallet_secret() -> bytes:
    try:
        result = subprocess.run(
            ["kwallet-query", "-f", "Chrome Keys", "-r", "Chrome Safe Storage", "kdewallet"],
            capture_output=True,
            timeout=30,
            check=False,
        )
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise SyncError(f"Could not ask KWallet for Chrome's cookie key: {type(exc).__name__}") from None
    secret = result.stdout.rstrip(b"\n")
    if result.returncode != 0 or not secret:
        raise SyncError("KWallet has no Chrome cookie key (folder Chrome Keys, entry Chrome Safe Storage)")
    return secret


def _aes_128_cbc_decrypt(key: bytes, data: bytes) -> bytes | None:
    # hashlib's extension module already links libcrypto. The openssl command would put the key in argv.
    crypto = ctypes.CDLL(_hashlib.__file__)
    crypto.EVP_CIPHER_CTX_new.restype = ctypes.c_void_p
    crypto.EVP_aes_128_cbc.restype = ctypes.c_void_p
    context = ctypes.c_void_p(crypto.EVP_CIPHER_CTX_new())
    output = ctypes.create_string_buffer(len(data) + KEY_BYTES)
    written = ctypes.c_int()
    final = ctypes.c_int()
    try:
        cipher = ctypes.c_void_p(crypto.EVP_aes_128_cbc())
        if not crypto.EVP_DecryptInit_ex(context, cipher, None, key, IV):
            return None
        if not crypto.EVP_DecryptUpdate(context, output, ctypes.byref(written), data, len(data)):
            return None
        if not crypto.EVP_DecryptFinal_ex(context, ctypes.byref(output, written.value), ctypes.byref(final)):
            return None
        return output.raw[: written.value + final.value]
    finally:
        crypto.EVP_CIPHER_CTX_free(context)


def decrypt_cookie(host: str, encrypted: bytes, key: bytes) -> str:
    if not encrypted.startswith(KEYRING_PREFIX):
        raise SyncError("Chrome stored a CurseForge cookie in an encryption format this command does not know")
    plain = _aes_128_cbc_decrypt(key, encrypted[len(KEYRING_PREFIX):])
    digest = hashlib.sha256(host.encode()).digest()
    if plain is None or not plain.startswith(digest):
        raise SyncError("KWallet's Chrome cookie key does not decrypt the CurseForge cookies")
    value = plain[len(digest):]
    if any(byte <= 0x20 or byte >= 0x7F or byte == 0x3B for byte in value):
        raise SyncError("A CurseForge cookie holds characters that are not allowed in a header")
    return value.decode("ascii")


def _read_cookies(profile: Path) -> list[tuple[str, str]]:
    database = profile / "Cookies"
    if not database.is_file():
        raise SyncError(f"Chrome has no cookie database at {database}")
    now = int((time.time() + CHROME_EPOCH_OFFSET_SECONDS) * 1_000_000)
    # immutable skips the locks, so a running Chrome is never blocked and nothing is copied.
    uri = f"file:{urllib.parse.quote(str(database))}?mode=ro&immutable=1"
    try:
        connection = sqlite3.connect(uri, uri=True)
        try:
            version = int(connection.execute("SELECT value FROM meta WHERE key = 'version'").fetchone()[0])
            rows = connection.execute(
                "SELECT host_key, name, encrypted_value FROM cookies "
                f"WHERE host_key IN ({','.join('?' * len(COOKIE_HOSTS))}) AND path = '/' "
                "AND top_frame_site_key = '' AND (has_expires = 0 OR expires_utc > ?)",
                (*COOKIE_HOSTS, now),
            ).fetchall()
        finally:
            connection.close()
    except sqlite3.Error as exc:
        raise SyncError(f"Could not read Chrome's cookie database: {type(exc).__name__}") from None
    if version < HOST_DIGEST_VERSION:
        raise SyncError(f"Chrome cookie database version {version} is older than {HOST_DIGEST_VERSION}")
    if not rows:
        raise signed_out("Chrome holds no CurseForge cookies")
    key = hashlib.pbkdf2_hmac("sha1", _wallet_secret(), KEY_SALT, KEY_ITERATIONS, KEY_BYTES)
    return [(name, decrypt_cookie(host, encrypted, key)) for host, name, encrypted in rows]


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """A followed redirect would carry the cookie header to another host."""

    def redirect_request(self, *_args: Any) -> None:
        return None


class ChromeSession:
    def __init__(self, profile: Path = CHROME_PROFILE) -> None:
        self._cookies = _read_cookies(profile)
        self._opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), _NoRedirect())

    def __repr__(self) -> str:
        return "ChromeSession()"

    def redact(self, text: str) -> str:
        """For error messages, which quote responses: a server may repeat a cookie back."""
        for _name, value in sorted(self._cookies, key=lambda cookie: -len(cookie[1])):
            if value:
                text = text.replace(value, "[cookie]")
        return text

    def request(self, method: str, path: str, body: bytes | None = None, content_type: str = "") -> dict[str, Any]:
        """Returns status, url (the redirect target if there is one), contentType, headers and text."""
        if not path.startswith("/_api/"):
            raise SyncError(f"Refusing a request outside the CurseForge author API: {path}")
        headers = {
            "Accept": "application/json",
            "Cache-Control": "no-store",
            "Cookie": "; ".join(f"{name}={value}" for name, value in self._cookies),
            "User-Agent": USER_AGENT,
        }
        if body is not None:
            headers["Content-Type"] = content_type
        request = urllib.request.Request(AUTHOR_ORIGIN + path, data=body, method=method, headers=headers)
        try:
            response = self._opener.open(request, timeout=REQUEST_TIMEOUT_SECONDS)
        except urllib.error.HTTPError as error:
            response = error
        except OSError as exc:
            raise SyncError(f"CurseForge {method} {path} failed: {exc}") from None
        with response:
            return {
                "status": response.status,
                "url": response.headers.get("Location") or AUTHOR_ORIGIN + path,
                "contentType": response.headers.get("Content-Type", ""),
                "mitigated": response.headers.get("cf-mitigated", ""),
                "text": response.read().decode("utf-8", errors="replace"),
            }

    def json_request(self, method: str, path: str, value: Any) -> dict[str, Any]:
        return self.request(method, path, json.dumps(value).encode(), "application/json")

    def upload(
        self, path: str, field_name: str, files: list[tuple[str, str, bytes]], fields: dict[str, str]
    ) -> dict[str, Any]:
        boundary = uuid.uuid4().hex
        body = bytearray()
        for name, value in fields.items():
            body += f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'.encode()
        for name, content_type, content in files:
            safe_name = urllib.parse.quote(name, safe=" ()+,;=@!'")
            body += (
                f'--{boundary}\r\nContent-Disposition: form-data; name="{field_name}"; filename="{safe_name}"\r\n'
                f"Content-Type: {content_type}\r\n\r\n"
            ).encode()
            body += content + b"\r\n"
        body += f"--{boundary}--\r\n".encode()
        return self.request("POST", path, bytes(body), f"multipart/form-data; boundary={boundary}")
