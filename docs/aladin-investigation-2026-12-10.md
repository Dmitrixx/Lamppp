# Aladin: investigation of the 503 `data` playback failure

Date: 2026-12-10  
Lampac version bundled by this branch: **1.93.2**  
Status: **root cause narrowed to the provider stream-resolution stage; no speculative provider patch applied**

## Findings

### 1. The failure is after catalog search

The upstream report [lampac-nextgen/lampac#373](https://github.com/lampac-nextgen/lampac/issues/373) describes the same failure pattern on an unmodified Lampac 1.91.1 Docker image:

- Aladin search returned HTTP 200.
- The provider player page returned HTTP 200.
- The first provider stream-resolver request returned HTTP 404.
- `/lite/aladin/video` then returned HTTP 503 with response body `data`.

The report says the issue was also reproduced with an older October build. That makes a projector-only Java, ARM32, WebView, or custom APK patch an unlikely primary explanation for that reported failure.

### 2. What Lampac 1.93.1 does on this route

The pinned upstream sources were inspected directly:

- `Modules/OnlineRUS/Aladin/ModInit.cs`
- `Modules/OnlineRUS/Aladin/ModuleConf.cs`
- `Modules/OnlineRUS/Aladin/Controller.cs`
- `Modules/OnlineRUS/Aladin/AladinBorth.cs`
- `Modules/OnlineRUS/Aladin/AladinGuard.cs`
- `Modules/OnlineRUS/Aladin/AladinWsSession.cs`

The module defaults are initialized by `ModuleInvoke.Init`; the upstream default sets Aladin enabled, the API host and link host, HTTP/2, reserve streams, and 2160p support. A user `init.conf` override can still disable or replace those values.

The playback route is:

1. `GET /lite/aladin/video` checks request access and enters the stream cache.
2. With no `secret_token`, it uses `ResolveBnsiStream`.
3. It requests the provider player page from the configured `linkhost`, passing the movie token, translation, season, and episode.
4. It extracts `viewporti` and `fileList`, then resolves the selected provider item ID.
5. It computes the `Borth` value and requests `/bnsi/movies/{actId}`.
6. If the response does not contain an HLS source, it may retry with the dynamic `Borth` computation.
7. If no HLS source is obtained, the cache returns `Fail("data")`; the public controller then emits the HTTP 503 `data` response.

Therefore **HTTP 503 with body `data` is a generic wrapper failure**, not the underlying provider status. The meaningful failure is earlier: HTML parsing, provider item selection, the BNSI request, or an empty HLS response.

The `AladinGuard` challenge flow (`/sarn` then `/vorf`) and WebSocket `edge_hash` handling are used for protected downstream stream/CDN requests. They are not evidence that the initial resolver request succeeded.

### 3. Current pinned release 1.93.2 still has no Aladin resolver fix

Lampac 1.93.2 was published on 2026-12-08 and is the release pinned by this branch and used by the installer. Its release notes mention a Gencit playlist-lookup fix, not an Aladin change. The same seven main Aladin source files were compared between 1.93.1 and 1.93.2: all seven are byte-for-byte identical. Therefore the runtime upgrade to 1.93.2 does not address the resolver failure described in #373.

### 4. 1.93.1 does not contain a fix for the reported 1.91.1 resolver failure

The seven main Aladin source files (`Controller.cs`, `ModInit.cs`, `ModuleConf.cs`, `Model.cs`, `AladinBorth.cs`, `AladinGuard.cs`, and `AladinWsSession.cs`) were compared between 1.91.1 and 1.93.1: all seven are byte-for-byte identical. The resolver, Borth, challenge, and WebSocket code therefore did not change between those tags.

This does not prove that the provider will return 404 on every title or every host today. It does mean the version bump alone cannot be treated as a confirmed fix for issue #373.

### 5. Do not confuse three different Aladin failures

| Upstream item | Failure stage | What it describes |
|---|---|---|
| [#373](https://github.com/lampac-nextgen/lampac/issues/373) | Provider stream resolution | Search/player page succeed, resolver returns 404, Lampac returns 503 `data` |
| [#350](https://github.com/lampac-nextgen/lampac/pull/350) | TLS / CDN requests | Proposal to use `libcurl-impersonate` for browser-like TLS; report mentions CDN 403 |
| [#355](https://github.com/lampac-nextgen/lampac/pull/355) | Lampac stream proxy URL | Proposal to force MD5 header storage to avoid 414 URI Too Long when `Accepts-Controls` makes proxy URLs oversized |

The latter two are separate problems and are not a demonstrated fix for the resolver 404 in #373. Both PRs were still open when inspected on 2026-12-10; they are not part of the pinned 1.93.1 controller.

## Current state of the `player` branch

- No custom Aladin resolver, mirror list, UA spoofing, native TLS shim, or HTML-regex patch has been added.
- The branch keeps the official Lampac 1.93.1 Aladin module instead of restoring earlier experimental patches.
- This is intentional: the previous experiments mixed resolver fallback, TLS impersonation, host failover, HTML parsing, and proxy URL workarounds. Some intermediate revisions also contained malformed regular-expression escaping. Reintroducing that bundle would make the actual failure harder to isolate and would risk breaking a source that currently works.

## Next diagnostic that will distinguish the remaining causes

On the projector, reproduce one failing Aladin episode and export the Lampac log immediately afterwards. The useful evidence is the sequence and status of:

- the provider player-page GET;
- extraction of `viewporti` and `fileList`;
- selected provider item ID;
- BNSI POST status and whether the response contains `hlsSource`;
- any subsequent `/sarn`, `/vorf`, WebSocket, or CDN response.

Do not send the Aladin token, cookies, Authorization header, or full signed URLs. The existing log exporter is intended to redact credentials. A sanitized log from the actual HAKU device is required before choosing a local code change.

## Decision

Do not add a hard-coded mirror or rotate provider tokens to mask this error. First capture the failing stage on the actual device. If the failure is the same BNSI resolver 404, it is likely an upstream provider/API change; if the failure occurs later (403 TLS, 414 proxy URL, challenge or CDN token), it is a different issue with a different fix.
