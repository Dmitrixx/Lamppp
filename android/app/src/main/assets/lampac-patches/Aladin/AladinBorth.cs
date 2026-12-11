using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using Jint;

namespace Aladin;

public static class AladinBorth
{
    private static readonly ConcurrentDictionary<string, string> _scriptRunnerCache = new();
    private static readonly HttpClient _httpClient = new(new HttpClientHandler
    {
        AutomaticDecompression = System.Net.DecompressionMethods.All
    })
    {
        Timeout = TimeSpan.FromSeconds(15)
    };

    #region Fast Static Algorithm
    private static string Zy(string zj, bool zr = false)
    {
        int zs = zj.Length;
        if (zs <= 0) return zj;
        int zb = 0;
        while ((1 << zb) < zs) zb++;

        int Zk(int q1)
        {
            if (q1 == 0) return 0;
            int q2 = 1;
            while (q1 > 1) { q2++; q1 >>= 1; }
            return q2;
        }

        int[] zp_counts = new int[zb + 1];
        for (int zl = 0; zl < zs; zl++) zp_counts[Zk(zl)]++;

        string[] zp = new string[zb + 1];
        int zf = 0;
        for (int zh = zb; zh >= 0; zh--)
        {
            int zx = zp_counts[zh];
            zp[zh] = zj.Substring(zf, zx);
            zf += zx;
        }

        int[] zy_idx = new int[zb + 1];
        char[] zw = new char[zs];
        for (int zv = 0; zv < zs; zv++)
        {
            int zk = Zk(zv);
            zw[zv] = zp[zk][zy_idx[zk]++];
        }

        string q0 = new string(zw);
        if (zr && q0.Length > 1) q0 = q0.Substring(1) + q0[0];
        return q0;
    }

    private static string Zz(string zj, bool zr = false)
    {
        int zs = zj.Length;
        if (zs <= 0) return zj;
        int zb = 0;
        while ((1 << zb) < zs) zb++;

        int Zk(int q0)
        {
            if (q0 == 0) return zb;
            int q1 = 0;
            while ((1 & q0) == 0) { q1++; q0 >>= 1; }
            return q1;
        }

        int[] zp_counts = new int[zb + 1];
        for (int zl = 0; zl < zs; zl++) zp_counts[Zk(zl)]++;

        string[] zp = new string[zb + 1];
        int zf = 0;
        for (int zh = 0; zh <= zb; zh++)
        {
            zp[zh] = zj.Substring(zf, zp_counts[zh]);
            zf += zp_counts[zh];
        }

        int[] zx = new int[zb + 1];
        char[] zy_chars = new char[zs];
        for (int zw = 0; zw < zs; zw++)
        {
            int zv = Zk(zw);
            zy_chars[zw] = zp[zv][zx[zv]++];
        }

        string zk_res = new string(zy_chars);
        if (zr && zk_res.Length > 2) zk_res = zk_res.Substring(zk_res.Length - 2) + zk_res.Substring(0, zk_res.Length - 2);
        return zk_res;
    }

    private static bool IsPrime(int n)
    {
        if (n < 2) return false;
        if (n % 2 == 0) return n == 2;
        for (int w = 3; w * w <= n; w += 2)
            if (n % w == 0) return false;
        return true;
    }

    private static string Z9(string zj, bool zr = false)
    {
        int zs = zj.Length;
        if (zs <= 1) return zj;
        int w = Math.Max(2, zs + 1);
        while (!IsPrime(w)) w++;
        int zk = w;

        bool[] zp_visited = new bool[zs];
        List<int> zl = new List<int>(zs);
        int zp = 0;
        while (zl.Count < zs)
        {
            zp = (zp + 2) % zk;
            if (zp < zs && !zp_visited[zp])
            {
                zl.Add(zp);
                zp_visited[zp] = true;
            }
        }

        char[] zf = new char[zs];
        for (int zh = 0; zh < zs; zh++) zf[zl[zh]] = zj[zh];
        string zx = new string(zf);
        if (zr && zx.Length > 1) zx = zx.Substring(1) + zx[0];
        return zx;
    }

    public static string Compute(string viewporti, string fingerprintHash = null)
    {
        if (string.IsNullOrEmpty(viewporti)) return string.Empty;
        string transformed = Z9(Zz(Zy(viewporti, false), false), false);
        return FormatBorth(transformed, fingerprintHash);
    }
    #endregion

    #region Dynamic JS Runtime Extraction
    public static async Task<string> ComputeFromHtmlAsync(
        string playerHtml,
        string viewporti,
        string linkHost,
        string referer = null,
        string fingerprintHash = null,
        AladinBrowser browser = null)
    {
        if (string.IsNullOrEmpty(playerHtml) || string.IsNullOrEmpty(viewporti))
            return Compute(viewporti, fingerprintHash);

        try
        {
            var scriptTags = Regex.Matches(
                playerHtml,
                @"<script[^>]+src=[""']([^""']+\.js(?:\?[^""']*)?)[""'][^>]*>",
                RegexOptions.IgnoreCase);

            var scriptPaths = new List<string>();
            foreach (Match scriptTag in scriptTags)
            {
                string candidate = scriptTag.Groups[1].Value;
                if (string.IsNullOrWhiteSpace(candidate) ||
                    candidate.StartsWith("data:", StringComparison.OrdinalIgnoreCase))
                    continue;

                // The first script in the bundle is commonly runtime.js; it only
                // loads chunks and does not contain the Borth transform functions.
                string fileName = candidate.Split('?')[0];
                if (fileName.Contains("runtime", StringComparison.OrdinalIgnoreCase))
                    continue;

                if (!scriptPaths.Contains(candidate, StringComparer.OrdinalIgnoreCase))
                    scriptPaths.Add(candidate);
            }

            // Inspect the app entry point first, then the remaining build chunks.
            scriptPaths = scriptPaths
                .OrderBy(x => x.Contains("/app", StringComparison.OrdinalIgnoreCase) ? 0 : 1)
                .Take(4)
                .ToList();

            AladinNative.Diagnostic($"BORTH_SCRIPT_COUNT count={scriptPaths.Count} host={new Uri(linkHost).Host}");
            string runnerCode = null;
            foreach (string scriptPath in scriptPaths)
            {
                string scriptUrl = Uri.TryCreate(scriptPath, UriKind.Absolute, out var absolute)
                    ? absolute.ToString()
                    : new Uri(new Uri(linkHost.TrimEnd('/') + "/"), scriptPath).ToString();

                if (!_scriptRunnerCache.TryGetValue(scriptUrl, out runnerCode))
                {
                    string jsContent;
                    if (browser != null && CurlClient.IsAvailable)
                    {
                        var scriptResponse = await Task.Run(() => browser.Get(
                            scriptUrl,
                            AladinRequestKind.Script,
                            string.IsNullOrWhiteSpace(referer) ? $"{linkHost.TrimEnd('/')}/" : referer,
                            origin: null,
                            timeoutMilliseconds: 10000)).ConfigureAwait(false);

                        if (scriptResponse.Status != 200 || string.IsNullOrEmpty(scriptResponse.Body))
                        {
                            AladinNative.Diagnostic($"BORTH_SCRIPT_HTTP status={scriptResponse.Status} index={scriptPaths.IndexOf(scriptPath) + 1}");
                            runnerCode = null;
                            continue;
                        }

                        jsContent = scriptResponse.Body;
                    }
                    else
                    {
                        using var req = new HttpRequestMessage(HttpMethod.Get, scriptUrl);
                        req.Headers.Add("User-Agent", AladinBrowser.UserAgent);
                        req.Headers.Add("Referer", string.IsNullOrWhiteSpace(referer) ? $"{linkHost.TrimEnd('/')}/" : referer);
                        req.Headers.Add("sec-ch-ua", AladinBrowser.SecChUa);
                        req.Headers.Add("sec-ch-ua-mobile", "?0");
                        req.Headers.Add("sec-ch-ua-platform", "\"macOS\"");
                        req.Headers.Add("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7");

                        using var resp = await _httpClient.SendAsync(req);
                        if (!resp.IsSuccessStatusCode)
                        {
                            runnerCode = null;
                            continue;
                        }

                        jsContent = await resp.Content.ReadAsStringAsync();
                    }
                    runnerCode = ExtractRunnerFromJs(jsContent);
                    if (!string.IsNullOrEmpty(runnerCode))
                    {
                        _scriptRunnerCache.TryAdd(scriptUrl, runnerCode);
                        AladinNative.Diagnostic($"BORTH_SCRIPT_MATCH index={scriptPaths.IndexOf(scriptPath) + 1}");
                    }
                }

                if (!string.IsNullOrEmpty(runnerCode))
                    break;
            }

            if (!string.IsNullOrEmpty(runnerCode))
            {
                string transformed = ExecuteRunnerWithJint(runnerCode, viewporti);
                if (!string.IsNullOrEmpty(transformed))
                {
                    AladinNative.Diagnostic($"BORTH_DYNAMIC_READY length={transformed.Length}");
                    return FormatBorth(transformed, fingerprintHash);
                }
            }
        }
        catch
        {
            // Fall back to compiled static implementation
        }

        return Compute(viewporti, fingerprintHash);
    }

    private static string ExtractRunnerFromJs(string appJs)
    {
        try
        {
            var a0zMatch = Regex.Match(appJs, @"function\s+a0Z\(\)\{[\s\S]+?return\s+a0Z\(\);\s*\}");
            if (!a0zMatch.Success) return null;

            var rotMatch = Regex.Match(appJs, @"\(function\([a-zA-Z0-9_$,\s]+\)\{[\s\S]+?\}\(a0Z,[\s\S]+?\)\);");
            if (!rotMatch.Success) return null;

            var zyMatch = Regex.Match(appJs, @"function\s+zy\(zj\)\{[\s\S]+?return\s+zR&&q0[\s\S]+?q0;\}");
            var zZMatch = Regex.Match(appJs, @"function\s+zZ\(zj\)\{[\s\S]+?return\s+zR&&zk[\s\S]+?zk;\}");
            var z9Match = Regex.Match(appJs, @"function\s+z9\(zj\)\{[\s\S]+?return\s+zR&&zx[\s\S]+?zx;\}");

            if (!zyMatch.Success || !zZMatch.Success || !z9Match.Success)
                return null;

            var sb = new StringBuilder();
            sb.AppendLine(a0zMatch.Value);
            sb.AppendLine(rotMatch.Value);
            sb.AppendLine(@"
                function a0y(Z,y){Z=Z-(0x1a5c+0x5d*-0x23+-0xbf7);var M=a0Z();var a=M[Z];return a;}
                function a0qw(Z,y){return a0y(Z- -0x195,y);}
                function qk(Z,y){return a0qw(Z-0x314,y);}
            ");
            sb.AppendLine(zyMatch.Value);
            sb.AppendLine(zZMatch.Value);
            sb.AppendLine(z9Match.Value);
            sb.AppendLine(@"
                function computeBorth(vp) {
                    return z9(zZ(zy(vp, false), false), false);
                }
            ");

            return sb.ToString();
        }
        catch
        {
            return null;
        }
    }

    private static string ExecuteRunnerWithJint(string runnerCode, string viewporti)
    {
        try
        {
            var engine = new Engine();
            engine.Execute(runnerCode);
            var result = engine.Invoke("computeBorth", viewporti);
            return result?.AsString();
        }
        catch
        {
            return null;
        }
    }

    private static string FormatBorth(string transformed, string fingerprintHash = null)
    {
        string fingerprint = fingerprintHash;
        if (!AladinGuard.IsFingerprintHash(fingerprint))
        {
            using var sha = SHA256.Create();
            byte[] hashBytes = sha.ComputeHash(Encoding.UTF8.GetBytes("fingerprint-alloha"));
            var sb = new StringBuilder(64);
            foreach (byte b in hashBytes)
                sb.Append(b.ToString("x2"));
            fingerprint = sb.ToString();
        }
        return $"{fingerprint}|{transformed}";
    }
    #endregion
}
