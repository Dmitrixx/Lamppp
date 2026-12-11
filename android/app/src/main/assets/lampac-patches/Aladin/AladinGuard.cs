using System;
using System.Collections.Concurrent;
using System.Net;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace Aladin;

/// <summary>
/// Obtains the provider's short-lived browser token through the /sarn -> /vorf
/// challenge. The token is the 64-hex prefix shared by Borth and Accepts-Controls.
/// </summary>
public sealed class AladinGuard
{
    private static readonly ConcurrentDictionary<string, AladinGuard> Instances = new();

    private readonly string _linkHost;
    private readonly SemaphoreSlim _lock = new(1, 1);
    private readonly AladinBrowser _browser;
    private readonly HttpClient _fallbackClient;
    private string _token;
    private DateTime _tokenTime = DateTime.MinValue;
    private static readonly TimeSpan TokenTtl = TimeSpan.FromSeconds(90);
    private const int RequestTimeoutMs = 8000;

    private const string SecChUa = AladinBrowser.SecChUa;

    private AladinGuard(string linkHost)
    {
        _linkHost = linkHost.TrimEnd('/');
        var conf = ModInit.conf;
        if (conf != null)
            _browser = new AladinBrowser(conf, _linkHost);

        var handler = new HttpClientHandler
        {
            AutomaticDecompression = DecompressionMethods.All,
            CookieContainer = new CookieContainer(),
            UseCookies = true
        };
        _fallbackClient = new HttpClient(handler)
        {
            Timeout = TimeSpan.FromMilliseconds(RequestTimeoutMs)
        };
    }

    public static AladinGuard ForHost(string linkHost)
    {
        string host = (string.IsNullOrWhiteSpace(linkHost)
            ? "https://scalp-as.stloadi.live"
            : linkHost.TrimEnd('/'));

        return Instances.GetOrAdd(host, value => new AladinGuard(value));
    }

    public static string GetLiveToken(string linkHost)
        => ForHost(linkHost).GetCachedToken();

    public string GetCachedToken()
    {
        if (!string.IsNullOrEmpty(_token) &&
            DateTime.UtcNow - _tokenTime < TokenTtl + TokenTtl)
            return _token;

        return null;
    }

    public Task<string> GetTokenAsync()
        => GetTokenAsync(null);

    internal async Task<string> GetTokenAsync(AladinBrowser browser)
    {
        if (!string.IsNullOrEmpty(_token) && DateTime.UtcNow - _tokenTime < TokenTtl)
            return _token;

        await _lock.WaitAsync().ConfigureAwait(false);
        try
        {
            if (!string.IsNullOrEmpty(_token) && DateTime.UtcNow - _tokenTime < TokenTtl)
                return _token;

            return await FetchTokenAsync(browser ?? _browser).ConfigureAwait(false);
        }
        finally
        {
            _lock.Release();
        }
    }

    private async Task<string> FetchTokenAsync(AladinBrowser browser)
    {
        try
        {
            string sarnJson = await GetSarnAsync(browser).ConfigureAwait(false);
            if (string.IsNullOrWhiteSpace(sarnJson))
            {
                AladinNative.Diagnostic($"GUARD_SARN_EMPTY host={new Uri(_linkHost).Host}");
                return _token;
            }

            using var sarnDocument = JsonDocument.Parse(sarnJson);
            var root = sarnDocument.RootElement;

            if (!root.TryGetProperty("challenge", out var challengeProperty) ||
                !root.TryGetProperty("nonce", out var nonceProperty))
                return _token;

            string challenge = challengeProperty.GetString();
            string nonce = nonceProperty.GetString();
            string uap = root.TryGetProperty("uap", out var uapProperty)
                ? uapProperty.GetString() ?? string.Empty
                : string.Empty;

            if (string.IsNullOrWhiteSpace(challenge) || string.IsNullOrWhiteSpace(nonce))
                return _token;

            string proof = Sha256Hex($"{nonce}||{uap}|||");
            string body = JsonSerializer.Serialize(new
            {
                challenge,
                proof,
                parentOrigin = "",
                referrer = _linkHost + "/"
            });

            string vorfJson = await PostVorfAsync(browser, body).ConfigureAwait(false);
            if (string.IsNullOrWhiteSpace(vorfJson))
            {
                AladinNative.Diagnostic($"GUARD_VORF_EMPTY host={new Uri(_linkHost).Host}");
                return _token;
            }

            using var vorfDocument = JsonDocument.Parse(vorfJson);
            var vorfRoot = vorfDocument.RootElement;

            if (!vorfRoot.TryGetProperty("ok", out var okProperty) ||
                okProperty.ValueKind != JsonValueKind.True ||
                !vorfRoot.TryGetProperty("token", out var tokenProperty))
                return _token;

            string token = tokenProperty.GetString();
            if (!IsFingerprintHash(token))
            {
                AladinNative.Diagnostic($"GUARD_TOKEN_INVALID host={new Uri(_linkHost).Host}");
                return _token;
            }

            _token = token.ToLowerInvariant();
            _tokenTime = DateTime.UtcNow;
            AladinNative.Diagnostic($"GUARD_TOKEN_READY host={new Uri(_linkHost).Host} length=64");
            return _token;
        }
        catch (Exception ex)
        {
            AladinNative.Diagnostic($"GUARD_FAILED host={new Uri(_linkHost).Host} error={ex.GetType().Name}");
            return _token;
        }
    }

    private async Task<string> GetSarnAsync(AladinBrowser browser)
    {
        if (browser != null && CurlClient.IsAvailable)
        {
            try
            {
                var response = await Task.Run(() => browser.Get(
                    _linkHost + "/sarn",
                    AladinRequestKind.Guard,
                    _linkHost + "/",
                    origin: null,
                    timeoutMilliseconds: RequestTimeoutMs)).ConfigureAwait(false);

                if (response.Status == 200 && !string.IsNullOrWhiteSpace(response.Body))
                    return response.Body;
            }
            catch
            {
                // Try the standard HTTP handler below.
            }
        }

        using var request = new HttpRequestMessage(HttpMethod.Get, _linkHost + "/sarn");
        AddFallbackHeaders(request, includeOrigin: false);
        using var responseMessage = await _fallbackClient.SendAsync(request).ConfigureAwait(false);
        if (!responseMessage.IsSuccessStatusCode)
            return null;

        return await responseMessage.Content.ReadAsStringAsync().ConfigureAwait(false);
    }

    private async Task<string> PostVorfAsync(AladinBrowser browser, string body)
    {
        if (browser != null && CurlClient.IsAvailable)
        {
            try
            {
                var response = await Task.Run(() => browser.Send(
                    "POST",
                    _linkHost + "/vorf",
                    body,
                    AladinRequestKind.GuardPost,
                    referer: _linkHost + "/",
                    origin: _linkHost,
                    timeoutMilliseconds: RequestTimeoutMs)).ConfigureAwait(false);

                if (response.Status == 200 && !string.IsNullOrWhiteSpace(response.Body))
                    return response.Body;
            }
            catch
            {
                // Try the standard HTTP handler below.
            }
        }

        using var request = new HttpRequestMessage(HttpMethod.Post, _linkHost + "/vorf")
        {
            Content = new StringContent(body, Encoding.UTF8, "application/json")
        };
        AddFallbackHeaders(request, includeOrigin: true);
        using var responseMessage = await _fallbackClient.SendAsync(request).ConfigureAwait(false);
        if (!responseMessage.IsSuccessStatusCode)
            return null;

        return await responseMessage.Content.ReadAsStringAsync().ConfigureAwait(false);
    }

    private void AddFallbackHeaders(HttpRequestMessage request, bool includeOrigin)
    {
        request.Headers.TryAddWithoutValidation("User-Agent", AladinBrowser.UserAgent);
        request.Headers.TryAddWithoutValidation("sec-ch-ua", SecChUa);
        request.Headers.TryAddWithoutValidation("sec-ch-ua-mobile", "?0");
        request.Headers.TryAddWithoutValidation("sec-ch-ua-platform", "\"macOS\"");
        request.Headers.TryAddWithoutValidation("Accept", "application/json, text/plain, */*");
        request.Headers.TryAddWithoutValidation("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7");
        request.Headers.TryAddWithoutValidation("Referer", _linkHost + "/");
        if (includeOrigin)
            request.Headers.TryAddWithoutValidation("Origin", _linkHost);
        request.Headers.TryAddWithoutValidation("X-Requested-With", "XMLHttpRequest");
        request.Headers.TryAddWithoutValidation("sec-fetch-site", "same-origin");
        request.Headers.TryAddWithoutValidation("sec-fetch-mode", "cors");
        request.Headers.TryAddWithoutValidation("sec-fetch-dest", "empty");
    }

    public static bool IsFingerprintHash(string value)
        => !string.IsNullOrEmpty(value) && Regex.IsMatch(value, "^[0-9a-fA-F]{64}$");

    private static string Sha256Hex(string value)
    {
        using var sha = SHA256.Create();
        byte[] hash = sha.ComputeHash(Encoding.UTF8.GetBytes(value ?? string.Empty));
        var result = new StringBuilder(64);
        foreach (byte item in hash)
            result.Append(item.ToString("x2"));
        return result.ToString();
    }
}
