using Microsoft.AspNetCore.Mvc;
using Shared.Attributes;
using Shared;
using Shared.Models.Base;
using Shared.Models.Templates;
using Shared.Services;
using Shared.Services.Pools;
using System;
using System.Collections.Generic;
using System.Linq;
using System.Net.Http;
using System.Text;
using System.Threading.Tasks;
using System.Web;

namespace Aladin;

public class AladinController : BaseOnlineController<ModuleConf>
{
    static readonly HttpClient http2Client = FriendlyHttp.CreateHttp2Client();

    List<HeadersModel> bearer;

    public AladinController() : base(ModInit.conf)
    {
        requestInitialization += () =>
        {
            if (init.httpversion == 2)
                httpHydra.RegisterHttp(http2Client);

            bearer = HeadersModel.Init(
                ("Authorization", $"Bearer {init.token}"),
                ("Accept", "application/json")
            );
        };

        loadKitInitialization = (j, i, c) =>
        {
            if (j.ContainsKey("m4s"))
                i.m4s = c.m4s;

            i.token = c.token;

            return i;
        };
    }

    [HttpGet, Staticache(manually: true)]
    [Route("lite/aladin")]
    async public Task<ActionResult> Index(string orid, string imdb_id, long kinopoisk_id, string title, string original_title, byte serial, string original_language, short year, int t = -1, short s = -1, bool rjson = false, bool similar = false)
    {
        if (string.IsNullOrEmpty(orid))
        {
            if (similar || (0 >= kinopoisk_id && string.IsNullOrEmpty(imdb_id)))
                return await RouteToSpiderSearch(title);
        }

        if (await IsRequestBlocked())
            return badInitMsg;

        #region search
    rhubFallback:

        string memKey = string.IsNullOrEmpty(orid)
            ? $"aladin:search:{imdb_id}:{kinopoisk_id}"
            : $"aladin:search:{orid}";

        var cache = await InvokeCacheResult<ContentRoot>(memKey, TimeSpan.FromHours(4), async e =>
        {
            ContentRoot root = !string.IsNullOrEmpty(orid)
                ? await httpHydra.Get<ContentRoot>($"{init.apihost}/movies/token/{orid}", safety: true, newheaders: bearer)
                : await httpHydra.Get<ContentRoot>($"{init.apihost}/movies/search?imdb={imdb_id}&kp={kinopoisk_id}", safety: true, newheaders: bearer);

            if (root?.data?.category?.slug != null)
                return e.Success(root);

            return e.Fail("root", refresh_proxy: true);
        });

        if (IsRhubFallback(cache))
            goto rhubFallback;

        if (!cache.IsSuccess)
            return OnError(cache.ErrorMsg);
        #endregion

        MediaItem data = cache.Value.data;
        string defaultargs = $"&orid={orid}&imdb_id={imdb_id}&kinopoisk_id={kinopoisk_id}&title={HttpUtility.UrlEncode(title)}&original_title={HttpUtility.UrlEncode(original_title)}&serial={serial}&year={year}&original_language={original_language}";

        if (cache.Value.data.category.slug is "movie" or "anime")
        {
            #region Фильм
            var mtpl = new MovieTpl(title, original_title);
            bool directors_cut = data.flags.directors_cut;

            foreach (var translation in data.translations)
            {
                int trId = translation.id;
                string link = $"{host}/lite/aladin/video?t={trId}&token_movie={data.token}" + defaultargs;
                string streamlink = accsArgs($"{link.Replace("/video", "/video.m3u8")}&play=true");

                bool uhd = translation.uhd && init.m4s;
                string quality = uhd ? "2160p" : translation.quality;

                if (directors_cut && trId == 66)
                {
                    mtpl.Append(
                        "Режиссерская версия",
                        $"{link}&directors_cut=true",
                        "call",
                        $"{streamlink}&directors_cut=true",
                        voice_name: quality,
                        quality: uhd ? "2160p" : ""
                    );
                }

                mtpl.Append(
                    translation.name,
                    link,
                    "call",
                    streamlink,
                    voice_name: quality,
                    quality: uhd ? "2160p" : ""
                );
            }

            return ContentTpl(mtpl);
            #endregion
        }
        else
        {
            #region Сериал
            if (s == -1)
            {
                var tpl = new SeasonTpl(data.flags.uhd && init.m4s ? "2160p" : null);

                foreach (var season in data.seasons.OrderBy(x => x.season))
                {
                    tpl.Append(
                        $"{season.season} сезон",
                        $"{host}/lite/aladin?rjson={rjson}&s={season.season}{defaultargs}",
                        season.season.ToString()
                    );
                }

                return ContentTpl(tpl);
            }
            else
            {
                #region Перевод
                var vtpl = new VoiceTpl();
                var temp_translation = new HashSet<int>();

                int activTranslate = t;
                var selectedSeason = data.seasons?.FirstOrDefault(x => x.season == s);
                if (selectedSeason == null)
                    return OnError("selectedSeason");

                foreach (var episode in selectedSeason.episodes)
                {
                    foreach (var translation in episode.translations)
                    {
                        if (translation?.id > 0)
                        {
                            if (temp_translation.Add(translation.id))
                            {
                                if (activTranslate == -1)
                                    activTranslate = translation.id;

                                vtpl.Append(
                                    translation.name,
                                    activTranslate == translation.id,
                                    $"{host}/lite/aladin?rjson={rjson}&s={s}&t={translation.id}{defaultargs}"
                                );
                            }
                        }
                    }
                }
                #endregion

                var etpl = new EpisodeTpl(vtpl);

                foreach (var episode in selectedSeason.episodes)
                {
                    if (episode.translations != null && !episode.translations.Any(x => x.id == activTranslate))
                        continue;

                    string episodeNum = episode.episode.ToString();
                    string link = $"{host}/lite/aladin/video?t={activTranslate}&s={s}&e={episodeNum}&token_movie={data.token}" + defaultargs;

                    etpl.Append(
                        $"{episodeNum} серия",
                        title ?? original_title,
                        s,
                        episodeNum,
                        link,
                        "call",
                        streamlink: accsArgs($"{link.Replace("/video", "/video.m3u8")}&play=true")
                    );
                }

                return ContentTpl(etpl);
            }
            #endregion
        }
    }


    #region Video
    [HttpGet]
    [Route("lite/aladin/video")]
    [Route("lite/aladin/video.m3u8")]
    async public Task<ActionResult> Video(string token_movie, string title, string original_title, string t, int s, short e, bool play, bool directors_cut, long kinopoisk_id = 0, string imdb_id = null)
    {
        if (await IsRequestBlocked())
            return badInitMsg;

        int translation = int.TryParse(t, out int parsed) ? parsed : 0;

        Serilog.Log.Information(
            "Aladin video request received: translation {Translation}, season {Season}, episode {Episode}",
            translation, s, e);

        NativeStream stream;
        try
        {
            stream = await AladinNative.ResolveAsync(init, kinopoisk_id, imdb_id, token_movie, translation, s, e);
        }
        catch
        {
            stream = null;
        }

        if (stream == null)
        {
            AladinNative.Diagnostic($"LEGACY_FALLBACK translation={translation} season={s} episode={e}");
            Serilog.Log.Warning(
                "Aladin legacy fallback selected: native resolver returned no stream; translation {Translation}, season {Season}, episode {Episode}",
                translation, s, e);
            return await LegacyVideo(token_movie, title, original_title, t, s, e, play, directors_cut, kinopoisk_id, imdb_id);
        }

        AladinNative.Diagnostic($"NATIVE_SELECTED host={new Uri(stream.LinkHost).Host} translation={translation} season={s} episode={e}");
        Serilog.Log.Information(
            "Aladin native resolver selected: host {Host}, translation {Translation}, season {Season}, episode {Episode}",
            stream.Id, new Uri(stream.LinkHost).Host, translation, s, e);

        var streamquality = new StreamQualityTpl();

        List<KeyValuePair<string, Dictionary<string, List<string>>>> voices;
        lock (stream.Sync)
            voices = stream.Voices.ToList();

        foreach (var voice in voices)
        {
            foreach (var quality in voice.Value)
            {
                if (!init.m4s && (quality.Key == "1440" || quality.Key == "2160"))
                    continue;

                string link = $"{host}/lite/aladin/hls/{stream.Id}/v/{AladinNative.VoiceKey(voice.Key)}/{Uri.EscapeDataString(quality.Key)}.m3u8";
                streamquality.Append(link, quality.Key + "p");
            }
        }

        if (streamquality.IsEmpty)
            return OnError("streams");

        var first = streamquality.Firts();
        if (first == null || string.IsNullOrEmpty(first.link))
            return OnError("streams");

        if (play)
            return RedirectToPlay(first.link);

        var subtitles = new SubtitleTpl();
        foreach (var track in stream.Tracks)
            subtitles.Append(track.label, track.src);

        return ContentTo(VideoTpl.ToJson(
            "play",
            first.link,
            title ?? original_title,
            streamquality: streamquality,
            subtitles: subtitles,
            vast: init.vast,
            httpContext: HttpContext
        ));
    }

    [HttpGet]
    [Route("lite/aladin/hls/{id}/v/{voice}/{quality}")]
    async public Task<ActionResult> HlsPlaylist(string id, string voice, string quality)
    {
        if (quality.EndsWith(".m3u8", StringComparison.OrdinalIgnoreCase))
            quality = quality[..^5];

        var stream = AladinNative.Get(id, init.liveStreamTtl);
        if (stream == null)
            return NotFound();

        string voiceName;
        List<string> mirrors;
        lock (stream.Sync)
        {
            voiceName = stream.Voices.Keys.FirstOrDefault(x => AladinNative.VoiceKey(x) == voice);
            if (voiceName == null ||
                !stream.Voices.TryGetValue(voiceName, out var qualities) ||
                !qualities.TryGetValue(quality, out mirrors) ||
                mirrors.Count == 0)
                return NotFound();
        }

        string url = AladinNative.PickMirror(stream, voiceName, quality);
        if (string.IsNullOrEmpty(url))
            return NotFound();

        stream.Ws?.UpdateProgress(url);
        stream.Ws?.WaitForEdge(5000);
        string edgeHash = AladinNative.CdnControls(stream, init);

        var response = await Task.Run(() => stream.Browser.Send("GET", url, null, AladinRequestKind.Media, stream.PlayerUrl, stream.LinkHost, 30000, edgeHash));
        AladinNative.Diagnostic($"HLS_PLAYLIST_FETCH status={response.Status} cdn={new Uri(url).Host}");
        bool edgeRefreshed = false;
        bool transientRetried = false;
        int maxAttempts = Math.Max(1, mirrors.Count) + 1;

        for (int attempt = 0; response.Status != 200 && attempt < maxAttempts; attempt++)
        {
            bool cdnBlocked = response.Status == 403 &&
                string.Equals(response.Header("x-vd"), "client_blocked", StringComparison.OrdinalIgnoreCase);

            if (response.Status == 404 || cdnBlocked)
            {
                // The current CDN mirror is stale or explicitly blocks this client.
                AladinNative.MarkCdnDead(new Uri(url).Host);
                string nextUrl = AladinNative.Rebuild(stream, url);
                if (string.IsNullOrEmpty(nextUrl) || nextUrl == url)
                    break;

                url = nextUrl;
                edgeHash = AladinNative.CdnControls(stream, init);
                response = await Task.Run(() => stream.Browser.Send("GET", url, null, AladinRequestKind.Media, stream.PlayerUrl, stream.LinkHost, 30000, edgeHash));
                continue;
            }

            if (response.Status == 403 && !edgeRefreshed)
            {
                edgeRefreshed = true;
                await Task.Run(() => AladinNative.Refresh(stream, init));
                stream.Ws?.WaitForEdge(5000);
                edgeHash = AladinNative.CdnControls(stream, init);
                string refreshedUrl = AladinNative.Rebuild(stream, url);
                if (!string.IsNullOrEmpty(refreshedUrl))
                    url = refreshedUrl;

                response = await Task.Run(() => stream.Browser.Send("GET", url, null, AladinRequestKind.Media, stream.PlayerUrl, stream.LinkHost, 30000, edgeHash));
                continue;
            }

            if ((response.Status == 0 || response.Status == 429 || response.Status >= 500) && !transientRetried)
            {
                transientRetried = true;
                await Task.Delay(500);
                response = await Task.Run(() => stream.Browser.Send("GET", url, null, AladinRequestKind.Media, stream.PlayerUrl, stream.LinkHost, 30000, edgeHash));
                continue;
            }

            break;
        }

        AladinNative.Diagnostic($"HLS_PLAYLIST_RESULT status={response.Status} cdn={new Uri(url).Host}");
        if (response.Status != 200)
            return StatusCode(response.Status == 0 ? 502 : response.Status);

        if (string.IsNullOrEmpty(response.Body))
        {
            AladinNative.Diagnostic("HLS_PLAYLIST_EMPTY_BODY");
            return StatusCode(502);
        }

        string baseUrl = response.Target ?? url;
        string body = AladinHls.Rewrite(response.Body, uri =>
        {
            string absolute = AladinHls.Resolve(baseUrl, uri);
            return $"{host}/lite/aladin/hls/{id}/item/{stream.AddItem(absolute)}";
        }, init.m4s ? 2160 : 1080);

        Response.Headers["Cache-Control"] = "private, no-store";
        return Content(body, "application/vnd.apple.mpegurl");
    }

    [HttpGet]
    [Route("lite/aladin/hls/{id}/item/{key}")]
    async public Task<ActionResult> HlsItem(string id, string key)
    {
        var stream = AladinNative.Get(id, init.liveStreamTtl);
        if (stream == null)
            return NotFound();

        string url = stream.GetItem(key);
        if (string.IsNullOrEmpty(url))
            return NotFound();

        url = AladinNative.Rebuild(stream, url);
        stream.Ws?.UpdateProgress(url);
        stream.Ws?.WaitForEdge(5000);
        string edgeHash = AladinNative.CdnControls(stream, init);

        byte[] bytes = null;
        var response = await Task.Run(() => stream.Browser.FetchBytes(url, AladinRequestKind.Media, stream.PlayerUrl, stream.LinkHost, edgeHash, out bytes));
        AladinNative.Diagnostic($"HLS_ITEM_FETCH status={response.Status} cdn={new Uri(url).Host}");
        bool edgeRefreshed = false;
        bool transientRetried = false;

        for (int attempt = 0; response.Status < 200 || response.Status >= 300; attempt++)
        {
            if (attempt >= 4)
                break;

            bool cdnBlocked = response.Status == 403 &&
                string.Equals(response.Header("x-vd"), "client_blocked", StringComparison.OrdinalIgnoreCase);

            if (response.Status == 404 || cdnBlocked)
            {
                AladinNative.MarkCdnDead(new Uri(url).Host);
                string nextUrl = AladinNative.Rebuild(stream, url);
                if (string.IsNullOrEmpty(nextUrl) || nextUrl == url)
                    break;

                url = nextUrl;
                edgeHash = AladinNative.CdnControls(stream, init);
                response = await Task.Run(() => stream.Browser.FetchBytes(url, AladinRequestKind.Media, stream.PlayerUrl, stream.LinkHost, edgeHash, out bytes));
                continue;
            }

            if (response.Status == 403 && !edgeRefreshed)
            {
                edgeRefreshed = true;
                await Task.Run(() => AladinNative.Refresh(stream, init));
                stream.Ws?.WaitForEdge(5000);
                edgeHash = AladinNative.CdnControls(stream, init);
                string refreshedUrl = AladinNative.Rebuild(stream, url);
                if (!string.IsNullOrEmpty(refreshedUrl))
                    url = refreshedUrl;

                response = await Task.Run(() => stream.Browser.FetchBytes(url, AladinRequestKind.Media, stream.PlayerUrl, stream.LinkHost, edgeHash, out bytes));
                continue;
            }

            if ((response.Status == 429 || response.Status >= 500) && !transientRetried)
            {
                transientRetried = true;
                await Task.Delay(500);
                response = await Task.Run(() => stream.Browser.FetchBytes(url, AladinRequestKind.Media, stream.PlayerUrl, stream.LinkHost, edgeHash, out bytes));
                continue;
            }

            break;
        }

        AladinNative.Diagnostic($"HLS_ITEM_RESULT status={response.Status} bytes={bytes?.Length ?? 0} cdn={new Uri(url).Host}");
        if (bytes == null || response.Status < 200 || response.Status >= 300)
            return StatusCode(response.Status == 0 ? 502 : response.Status);

        if (AladinHls.IsPlaylist(bytes, response))
        {
            string baseUrl = response.Target ?? url;
            string body = AladinHls.Rewrite(Encoding.UTF8.GetString(bytes), uri =>
            {
                string absolute = AladinHls.Resolve(baseUrl, uri);
                return $"{host}/lite/aladin/hls/{id}/item/{stream.AddItem(absolute)}";
            }, init.m4s ? 2160 : 1080);

            Response.Headers["Cache-Control"] = "private, no-store";
            return Content(body, "application/vnd.apple.mpegurl");
        }

        return File(bytes, AladinHls.ContentType(response, false));
    }
    #endregion

    #region RouteToSpiderSearch
    [HttpGet, Staticache(manually: true)]
    [Route("lite/aladin-search")]
    async Task<ActionResult> LegacyVideo(string token_movie, string title, string original_title, string t, int s, short e, bool play, bool directors_cut, long kinopoisk_id = 0, string imdb_id = null)
    {
        Serilog.Log.Warning(
            "Aladin legacy resolver entered: translation {Translation}, season {Season}, episode {Episode}; requests from this path use the legacy HTTP client",
            t, s, e);

        if (await IsRequestBlocked(rch: !string.IsNullOrEmpty(init.secret_token), rch_check: !play))
            return badInitMsg;

        var cache = await InvokeCacheResult<DirectData>($"aladin:view:stream:{init.secret_token}:{init.token}:{token_movie}:{t}:{s}:{e}:{init.m4s}:{directors_cut}", 20, async cacheEntry =>
        {
            DirectData data = null;

            if (!string.IsNullOrEmpty(init.secret_token))
            {
                string userIp = requestInfo.IP;
                if (init.localip || init.streamproxy)
                {
                    userIp = await mylocalip();
                    if (userIp == null)
                        return cacheEntry.Fail("userIp");
                }

                #region url запроса
                var uri = StringBuilderPool.ThreadInstance;

                uri.Append($"{init.linkhost}/direct?secret_token={init.secret_token}&token_movie={token_movie}")
                   .Append($"&ip={userIp}&translation={t}");

                if (s > 0)
                    uri.Append($"&season={s}");

                if (e > 0)
                    uri.Append($"&episode={e}");

                if (init.m4s)
                    uri.Append("&av1=true");

                if (directors_cut)
                    uri.Append("&directors_cut");
                #endregion

                var root = await httpHydra.Get<DirectRoot>(uri.ToString(), safety: true);
                if (root?.data?.file?.hlsSource != null && root.data.file.hlsSource.Count > 0)
                    data = root.data;
            }

            if (data == null)
            {
                data = await ResolveBnsiStream(token_movie, t, s, e, kinopoisk_id, imdb_id);
            }

            if (data?.file?.hlsSource == null || data.file.hlsSource.Count == 0)
                return cacheEntry.Fail("data", refresh_proxy: true);

            return cacheEntry.Success(data);
        });

        if (!cache.IsSuccess)
            return OnError(cache.ErrorMsg);

        var data = cache.Value;

        #region subtitle
        var subtitles = new SubtitleTpl();

        foreach (var sub in data.file?.tracks ?? new List<Track>())
            subtitles.Append(sub.label, sub.src);
        #endregion

        List<StreamQualityDto> streams = null;

        string streamOrigin = !string.IsNullOrEmpty(data.linkHost) ? data.linkHost.TrimEnd('/') : (string.IsNullOrEmpty(init.linkhost) ? "https://scalp-as.stloadi.live" : init.linkhost.TrimEnd('/'));
        string edgeHash = AladinGuard.GetLiveToken(streamOrigin) ?? AladinSessionManager.GetGlobalEdgeHash();

        var streamHeaders = HeadersModel.Init(
            ("Origin", streamOrigin),
            ("Referer", streamOrigin + "/"),
            ("User-Agent", AladinBrowser.UserAgent)
        );
        if (!string.IsNullOrEmpty(edgeHash))
            streamHeaders.Add(new HeadersModel("Accepts-Controls", edgeHash));

        foreach (var hlsSource in data.file?.hlsSource ?? new List<HlsSource>())
        {
            // first or default
            if (streams == null || hlsSource.@default)
            {
                streams = new List<StreamQualityDto>(6);

                foreach (var q in hlsSource.quality ?? new Dictionary<string, string>())
                {
                    string file = q.Value;
                    if (init.reserve && hlsSource.reserve != null && hlsSource.reserve.TryGetValue(q.Key, out string reserve))
                        file += " or " + reserve;

                    streams.Add(new StreamQualityDto(HostStreamProxy(file, headers: streamHeaders, force_streamproxy: true, forceMd5: true), $"{q.Key}p"));
                }
            }
        }

        if (streams == null || streams.Count == 0)
            return OnError("streams");

        var streamquality = new StreamQualityTpl(streams);

        var first = streamquality.Firts();
        if (first == null)
            return OnError();

        if (play)
            return RedirectToPlay(first.link);

        #region segments
        var segments = new SegmentTpl();

        var dfile = data.file;
        string skipTime = dfile?.skipTime;
        string removeTime = dfile?.removeTime;

        if (skipTime != null && skipTime.Contains("-"))
        {
            foreach (string skp in skipTime.Split(","))
            {
                var range = skp.Trim().Split('-');
                if (range.Length >= 2 && int.TryParse(range[0].Trim(), out int start) && int.TryParse(range[1].Trim(), out int end))
                    segments.skip(start, end);
            }
        }

        if (removeTime != null && removeTime.Contains("-"))
        {
            foreach (string skp in removeTime.Split(","))
            {
                var range = skp.Trim().Split('-');
                if (range.Length >= 2 && int.TryParse(range[0].Trim(), out int start) && int.TryParse(range[1].Trim(), out int end))
                    segments.ad(start, end);
            }
        }
        #endregion

        return ContentTo(VideoTpl.ToJson(
            "play",
            first.link,
            (title ?? original_title),
            streamquality: streamquality,
            vast: init.vast,
            subtitles: subtitles,
            segments: segments,
            httpContext: HttpContext
        ));
    }

async Task<DirectData> ResolveBnsiStream(string token_movie, string t, int s, short e, long kinopoisk_id, string imdb_id)
    {
        string token = string.IsNullOrEmpty(init.token) ? init.secret_token : init.token;
        if (string.IsNullOrEmpty(token))
            return null;

        var hosts = new List<string>();
        void AddHost(string value)
        {
            if (string.IsNullOrWhiteSpace(value))
                return;

            string candidate = value.Trim().TrimEnd('/');
            if (!candidate.StartsWith("http", StringComparison.OrdinalIgnoreCase))
                candidate = "https://" + candidate;

            if (!hosts.Contains(candidate, StringComparer.OrdinalIgnoreCase))
                hosts.Add(candidate);
        }

        if (init.linkhosts != null)
        {
            foreach (string candidate in init.linkhosts)
                AddHost(candidate);
        }

        AddHost(init.linkhost);
        AddHost("https://polynoy-as.stravers.live");
        AddHost("https://wind-as.stravers.live");
        AddHost("https://scalp-as.stloadi.live");
        AddHost("https://quadrillion-as.allarknow.online");
        AddHost("https://Aport-as.allarknow.online");

        foreach (string linkHost in hosts)
        {
            try
            {
                var resolved = await ResolveBnsiStreamFromHost(linkHost, token, token_movie, t, s, e, kinopoisk_id, imdb_id);
                if (resolved != null)
                    return resolved;
            }
            catch (Exception ex)
            {
                Serilog.Log.Warning(ex,
                    "Aladin legacy host attempt failed: host {Host}, translation {Translation}, season {Season}, episode {Episode}",
                    new Uri(linkHost).Host, t, s, e);
            }
        }

        AladinNative.Diagnostic($"LEGACY_NO_HOST translation={t} season={s} episode={e} hosts={hosts.Count}");
        return null;
    }

    async Task<DirectData> ResolveBnsiStreamFromHost(string linkHost, string token, string token_movie, string t, int s, short e, long kinopoisk_id, string imdb_id)
    {
        var pUri = new System.Text.StringBuilder();
        pUri.Append($"{linkHost}/");
        if (!string.IsNullOrEmpty(token_movie))
            pUri.Append($"?token_movie={Uri.EscapeDataString(token_movie)}");
        else if (kinopoisk_id > 0)
            pUri.Append($"?kp={kinopoisk_id}");
        else if (!string.IsNullOrEmpty(imdb_id))
            pUri.Append($"?imdb={Uri.EscapeDataString(imdb_id)}");

        string separator = pUri.ToString().Contains('?') ? "&" : "?";
        pUri.Append(separator).Append("token=").Append(Uri.EscapeDataString(token));
        if (s > 0) pUri.Append($"&season={s}");
        if (e > 0) pUri.Append($"&episode={e}");
        pUri.Append("&hidden=trailerButton");

        string playerUrl = pUri.ToString();
        const string userAgent = AladinBrowser.UserAgent;
        const string secChUa = AladinBrowser.SecChUa;
        var playerHeaders = HeadersModel.Init(
            ("User-Agent", userAgent),
            ("Referer", init.referer ?? $"{linkHost}/"),
            ("sec-ch-ua", secChUa),
            ("sec-ch-ua-mobile", "?0"),
            ("sec-ch-ua-platform", "\"macOS\""),
            ("Accept-Language", string.IsNullOrWhiteSpace(init.acceptLanguage) ? "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7" : init.acceptLanguage),
            ("Upgrade-Insecure-Requests", "1")
        );

        AladinNative.Diagnostic($"LEGACY_PLAYER_GET host={new Uri(linkHost).Host} translation={t} season={s} episode={e}");
        string html = await httpHydra.Get(playerUrl, safety: true, addheaders: playerHeaders);
        if (string.IsNullOrEmpty(html))
        {
            AladinNative.Diagnostic($"LEGACY_PLAYER_EMPTY host={new Uri(linkHost).Host}");
            return null;
        }

        var vpMatch = System.Text.RegularExpressions.Regex.Match(html, @"name=[""']viewporti[""']\s+content=[""']([^""']+)[""']");
        if (!vpMatch.Success)
        {
            AladinNative.Diagnostic($"LEGACY_VIEWPORT_MISSING host={new Uri(linkHost).Host}");
            return null;
        }
        string viewporti = vpMatch.Groups[1].Value;

        var flMatch = System.Text.RegularExpressions.Regex.Match(html, @"fileList\s*=\s*JSON\.parse\('([^']+)'\);");
        if (!flMatch.Success)
            flMatch = System.Text.RegularExpressions.Regex.Match(html, @"fileList\s*=\s*JSON\.parse\(""([^""]+)""\);");
        if (!flMatch.Success)
        {
            AladinNative.Diagnostic($"LEGACY_FILELIST_MISSING host={new Uri(linkHost).Host}");
            return null;
        }

        string actId = null;
        try
        {
            string rawJson = flMatch.Groups[1].Value;
            var fl = Newtonsoft.Json.Linq.JObject.Parse(rawJson);
            int selectedTranslation = int.TryParse(t, out int parsedTranslation) ? parsedTranslation : 0;
            actId = AladinNative.ActIdFor(fl, selectedTranslation, s, e);
        }
        catch (Exception ex)
        {
            Serilog.Log.Warning(ex, "Aladin fileList parse failed for host {Host}", new Uri(linkHost).Host);
        }

        if (string.IsNullOrEmpty(actId) && s > 0 && e > 0)
        {
            AladinNative.Diagnostic($"LEGACY_EPISODE_TRANSLATION_MISSING host={new Uri(linkHost).Host} season={s} episode={e} translation={t}");
            return null;
        }

        if (string.IsNullOrEmpty(actId))
        {
            AladinNative.Diagnostic($"LEGACY_ACTID_MISSING host={new Uri(linkHost).Host}");
            return null;
        }

        // Refresh the provider's short-lived fingerprint before BNSI. The
        // public player traces show this same 64-hex value in Borth and CDN controls.
        string liveFingerprint = await AladinGuard.ForHost(linkHost).GetTokenAsync();
        string borthFingerprint = AladinGuard.IsFingerprintHash(liveFingerprint)
            ? liveFingerprint
            : init.fingerprintHash;
        AladinNative.Diagnostic($"LEGACY_BORTH_FINGERPRINT source={(AladinGuard.IsFingerprintHash(liveFingerprint) ? "guard" : "config")} host={new Uri(linkHost).Host}");

        string borth = AladinBorth.Compute(viewporti, borthFingerprint);
        string postUrl = $"{linkHost}/bnsi/movies/{actId}";
        var bnsiHeaders = HeadersModel.Init(
            ("User-Agent", userAgent),
            ("Origin", linkHost),
            ("Referer", playerUrl),
            ("Borth", borth),
            ("Accept", "application/json, text/plain, */*"),
            ("X-Requested-With", "XMLHttpRequest"),
            ("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8"),
            ("sec-ch-ua", secChUa),
            ("sec-ch-ua-mobile", "?0"),
            ("sec-ch-ua-platform", "\"Linux\""),
            ("sec-fetch-site", "same-origin"),
            ("sec-fetch-mode", "cors"),
            ("sec-fetch-dest", "empty"),
            ("Accept-Language", string.IsNullOrWhiteSpace(init.acceptLanguage) ? "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7" : init.acceptLanguage)
        );

        string audioParam = string.IsNullOrEmpty(t) ? "66" : t;
        string postData = $"token={Uri.EscapeDataString(token)}&av1={(init.m4s ? "true" : "false")}&autoplay=0&audio={Uri.EscapeDataString(audioParam)}&subtitle=";

        AladinNative.Diagnostic($"LEGACY_BNSI_POST host={new Uri(linkHost).Host} act={actId} translation={t} season={s} episode={e}");
        var bnsiResp = await httpHydra.Post<BnsiResponse>(postUrl, postData, safety: true, addheaders: bnsiHeaders);
        bool hasHls = bnsiResp?.hlsSource != null && bnsiResp.hlsSource.Count > 0;
        AladinNative.Diagnostic($"LEGACY_BNSI_RESULT host={new Uri(linkHost).Host} hasHls={hasHls}");

        Serilog.Log.Information(
            "Aladin legacy response: POST BNSI, host {Host}, playable HLS {HasHls}",
            new Uri(linkHost).Host, hasHls);

        if (!hasHls)
        {
            string dynamicBorth = await AladinBorth.ComputeFromHtmlAsync(html, viewporti, linkHost, playerUrl, borthFingerprint);
            if (!string.IsNullOrEmpty(dynamicBorth) && dynamicBorth != borth)
            {
                bnsiHeaders.RemoveAll(x => x.name == "Borth");
                bnsiHeaders.Add(new HeadersModel("Borth", dynamicBorth));
                bnsiResp = await httpHydra.Post<BnsiResponse>(postUrl, postData, safety: true, addheaders: bnsiHeaders);
                hasHls = bnsiResp?.hlsSource != null && bnsiResp.hlsSource.Count > 0;
                AladinNative.Diagnostic($"LEGACY_BNSI_DYNAMIC_BORTH host={new Uri(linkHost).Host} hasHls={hasHls}");
            }
        }

        if (!hasHls)
            return null;

        if (!string.IsNullOrEmpty(bnsiResp.pnr) && !string.IsNullOrEmpty(bnsiResp.pnk))
            AladinSessionManager.GetOrCreate(bnsiResp.pnr, bnsiResp.pnk, linkHost);

        _ = Task.Run(() => AladinGuard.ForHost(linkHost).GetTokenAsync());

        return new DirectData
        {
            linkHost = linkHost,
            file = new FileData
            {
                hlsSource = bnsiResp.hlsSource,
                tracks = bnsiResp.tracks
            }
        };
    }

async public Task<ActionResult> RouteToSpiderSearch(string title)
    {
        if (string.IsNullOrWhiteSpace(title))
            return OnError("title", gbcache: false);

        if (await IsRequestBlocked())
            return badInitMsg;

        var cache = await InvokeCacheResult<List<MediaItem>>($"aladin:search:{title}", TimeSpan.FromHours(4), async e =>
        {
            var root = await httpHydra.Get<SearchListRoot>($"{init.apihost}/movies/name/list?name={HttpUtility.UrlEncode(title)}", safety: true, newheaders: bearer);
            if (root?.data == null)
                return e.Fail("data", refresh_proxy: true);

            return e.Success(root.data);
        });

        return ContentTpl(cache, () =>
        {
            var stpl = new SimilarTpl(cache.Value.Count);

            foreach (var j in cache.Value)
            {
                stpl.Append(
                    j.name ?? j.original_name,
                    j.year.ToString(),
                    string.Empty,
                    $"{host}/lite/aladin?orid={j.token}",
                    PosterApi.Size(j.poster)
                );
            }

            return stpl;
        });
    }
    #endregion
}
