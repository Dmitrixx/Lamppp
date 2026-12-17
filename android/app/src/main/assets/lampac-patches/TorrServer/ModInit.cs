/*
 * Android PRoot compatibility patch for Lampac NextGen's TorrServer module.
 * Based on Lampac NextGen ModInit.cs; modified to select binaries by the actual
 * .NET process architecture and to prefer the Android ARMv7 asset.
 * Licensed under AGPL-3.0-or-later. See the accompanying LICENSE-AGPL-3.0.
 */

using Newtonsoft.Json;
using Newtonsoft.Json.Linq;
using Shared;
using Shared.Models.AppConf;
using Shared.Models.Events;
using Shared.Models.Module;
using Shared.Models.Module.Interfaces;
using Shared.Services;
using Shared.Services.Utilities;
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Threading;
using System.Threading.Tasks;

namespace TorrServer;

public class ModInit : IModuleLoaded
{
    #region static
    public static string modpath;
    public static ModuleConf conf;
    static readonly Serilog.ILogger Log = Serilog.Log.ForContext<ModInit>();

    static bool IsShutdown;

    public static string tspass = Convert.ToHexString(System.Security.Cryptography.RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();

    public static string homedir;

    public static string tspath;

    public static Process tsprocess;
    #endregion

    #region loaded
    public void Loaded(InitspaceModel baseconf)
    {
        modpath = baseconf.path;

        updateConf();
        EventListener.UpdateInitFile += updateConf;

        foreach (var m in conf.limit_map)
            CoreInit.conf.WAF.limit_map.Insert(0, m);

        CoreInit.BaseModPathWhiteList.Add("/ts/");

        #region homedir
        homedir = Directory.GetCurrentDirectory();
        if (string.IsNullOrWhiteSpace(homedir) || homedir == "/")
            homedir = string.Empty;

        homedir = Path.Combine(homedir, "data", "ts");
        #endregion

        #region tspath
        if (Environment.OSVersion.Platform == PlatformID.Win32NT)
        {
            tspath = Path.Combine(homedir, "TorrServer-windows-amd64.exe");
        }
        else
        {
            tspath = Path.Combine(homedir, "TorrServer-linux");

            if (File.Exists(tspath))
                Bash.Comand($"chmod +x {tspath}");
        }

        // The settings file must be created independently of the TorrServer binary.
        // Older installations may already have the binary but no valid BitTorr settings.
        Directory.CreateDirectory(homedir);
        string settingsPath = Path.Combine(homedir, "settings.json");
        if (!File.Exists(settingsPath))
            File.Copy($"{modpath}/settings.json", settingsPath, false);
        #endregion

        #region gst-libs
        if (Environment.OSVersion.Platform == PlatformID.Win32NT)
        {
            string settingPath = Path.Combine(homedir, "settings.json");

            if (File.Exists(settingPath) && Directory.Exists(Path.Combine("module", "GStreamer", "gst-libs", "win-x86_64")))
            {
                try
                {
                    var settings = JsonConvert.DeserializeObject<JObject>(File.ReadAllText(settingPath));
                    if (!settings.ContainsKey("gst"))
                    {
                        settings.Add("gst", new JObject()
                        {
                            ["gstVersion"] = 1.28,
                            ["gstPath"] = Path.Combine(Directory.GetCurrentDirectory(), "module", "GStreamer", "gst-libs", "win-x86_64")
                        });

                        File.WriteAllText(settingPath, JsonConvert.SerializeObject(settings, Formatting.Indented));
                    }
                }
                catch { }
            }
        }
        #endregion

        bool androidArm32Process =
            System.Runtime.InteropServices.RuntimeInformation.ProcessArchitecture == System.Runtime.InteropServices.Architecture.Arm;
        Version.TryParse(
            conf.releases.Replace("MatriX.", "", StringComparison.Ordinal).Trim(),
            out Version targetVersion
        );

        // Android ARM32 assets are published for current MatriX releases.
        // An old persisted pin would otherwise select the Linux ARMHF ET_EXEC
        // executable, which cannot be loaded by this Android PRoot runtime.
        if (androidArm32Process &&
            !string.Equals(conf.releases, "latest", StringComparison.OrdinalIgnoreCase) &&
            (targetVersion == null || targetVersion < new Version(141, 10)))
        {
            Log.Warning(
                "TorrServer ARM32 release {Release} is too old for the Android asset; upgrading runtime selection to MatriX.152.",
                conf.releases
            );
            conf.releases = "MatriX.152";
            targetVersion = new Version(152, 0);
        }

        File.WriteAllText(Path.Combine(homedir, "accs.db"), $"{{\"ts\":\"{tspass}\"}}");

        _ = Task.Run(async () =>
        {
            try
            {
            bool requireAndroidArm32Asset = androidArm32Process;
            Log.Warning(
                "TorrServer startup probe: process={Architecture}, release={Release}, AndroidARM32Required={Required}",
                System.Runtime.InteropServices.RuntimeInformation.ProcessArchitecture,
                conf.releases,
                requireAndroidArm32Asset
            );

            #region downloadUrl
            string downloadUrl;
            if (Environment.OSVersion.Platform == PlatformID.Win32NT)
            {
                downloadUrl = "https://github.com/YouROK/TorrServer/releases/latest/download/";
                if (conf.releases != "latest")
                    downloadUrl = $"https://github.com/YouROK/TorrServer/releases/download/{conf.releases}/";

                if (conf.releases == "latest" || targetVersion >= new Version(141, 10))
                {
                    downloadUrl += "TorrServer-gst-windows-amd64.exe";
                }
                else
                {
                    downloadUrl += "TorrServer-windows-amd64.exe";
                }
            }
            else
            {
                string uname = (await Bash.ComandAsync("uname -m")) ?? string.Empty;
                bool androidArm32Asset = System.Runtime.InteropServices.RuntimeInformation.ProcessArchitecture == System.Runtime.InteropServices.Architecture.Arm;
                string arch = System.Runtime.InteropServices.RuntimeInformation.ProcessArchitecture switch
{
    System.Runtime.InteropServices.Architecture.X64 => "amd64",
    System.Runtime.InteropServices.Architecture.X86 => "386",
    System.Runtime.InteropServices.Architecture.Arm64 => "arm64",
    System.Runtime.InteropServices.Architecture.Arm => uname.Contains("armv6") ? "arm5" : "arm7",
    _ => "amd64"
};

                downloadUrl = "https://github.com/YouROK/TorrServer/releases/latest/download/";
                if (conf.releases != "latest")
                    downloadUrl = $"https://github.com/YouROK/TorrServer/releases/download/{conf.releases}/";

                if (conf.releases == "latest" || targetVersion >= new Version(141, 10))
                {
                    if (arch is "amd64" or "arm64")
                        downloadUrl += $"TorrServer-gst-linux-{arch}";
                    else
                        downloadUrl += $"TorrServer-linux-{arch}";
                }
                else
                {
                    downloadUrl += $"TorrServer-linux-{arch}";
                }

                // The projector runs a 32-bit Android userspace on an ARMv8 kernel.
                // Use YouROK's Android ARMv7 build for supported MatriX releases;
                // /system and its Bionic linker are exposed inside this PRoot by pr-cli.
                if (androidArm32Asset &&
                    (conf.releases == "latest" || targetVersion >= new Version(141, 10)))
                {
                    downloadUrl = downloadUrl.Replace(
                        "TorrServer-linux-arm7",
                        "TorrServer-android-arm7",
                        StringComparison.Ordinal
                    );
                    Log.Warning("TorrServer Android ARM32 asset selected: {Asset}", Path.GetFileName(downloadUrl));
                }
                Log.Information(
                    "TorrServer asset decision: process={Architecture}, kernel={Kernel}, release={Release}, asset={Asset}",
                    System.Runtime.InteropServices.RuntimeInformation.ProcessArchitecture,
                    uname,
                    conf.releases,
                    Path.GetFileName(downloadUrl)
                );
            }
            #endregion

            if (Environment.OSVersion.Platform != PlatformID.Win32NT &&
                ExpectedTorrServerSha256(conf.releases, downloadUrl) == null)
            {
                throw new InvalidOperationException(
                    "Для TorrServer " + conf.releases + " нет закреплённого SHA-256. Запуск неподтверждённого бинарника заблокирован."
                );
            }

            #region updatet/install
            async Task install()
            {
                try
                {
                    string assetMarkerPath = Path.Combine(homedir, ".lampa-torrserver-asset");
                    string installedAssetMarker = File.Exists(assetMarkerPath) ? File.ReadAllText(assetMarkerPath) : null;
                    string standardAssetUrl = downloadUrl.Replace("TorrServer-gst-linux-", "TorrServer-linux-", StringComparison.Ordinal);
                    string standardAssetName = Path.GetFileName(standardAssetUrl);
                    bool installedStandardFallback = !string.IsNullOrEmpty(installedAssetMarker) &&
                        installedAssetMarker.StartsWith(conf.releases + "|", StringComparison.OrdinalIgnoreCase) &&
                        installedAssetMarker.EndsWith(standardAssetName, StringComparison.Ordinal);
                    if (installedStandardFallback)
                        downloadUrl = standardAssetUrl;
                    string desiredAssetMarker = conf.releases + "|" + downloadUrl;
                    if (File.Exists(tspath) &&
                        !string.Equals(installedAssetMarker, desiredAssetMarker, StringComparison.Ordinal) &&
                        !installedStandardFallback)
                    {
                        File.Delete(tspath);
                    }

                    if (conf.releases == "latest")
                    {
                        var root = await Http.Get<JObject>("https://api.github.com/repos/YouROK/TorrServer/releases/latest");
                        if (root != null && root.ContainsKey("tag_name"))
                        {
                            string tagname = root.Value<string>("tag_name");
                            if (!string.IsNullOrEmpty(tagname))
                            {
                                if (!File.Exists($"{homedir}/tagname") || tagname != File.ReadAllText($"{homedir}/tagname"))
                                {
                                    if (File.Exists(tspath))
                                        File.Delete(tspath);

                                    File.WriteAllText($"{homedir}/tagname", tagname);
                                }
                            }
                        }
                    }

                    if (!File.Exists(tspath))
                    {
                        if (Environment.OSVersion.Platform == PlatformID.Win32NT)
                        {
                            tsprocess?.Dispose();
                            bool success = await Http.DownloadFile(downloadUrl, tspath, timeoutSeconds: 200);
                            if (success)
                            {
                                File.WriteAllText(assetMarkerPath, desiredAssetMarker);
                            }
                            else
                            {
                                File.Delete(tspath);
                            }
                        }
                        else
                        {
                            tsprocess?.Dispose();
                            bool success = await Http.DownloadFile(downloadUrl, tspath, timeoutSeconds: 200);
                            if (!success && Path.GetFileName(downloadUrl).StartsWith("TorrServer-gst-linux-", StringComparison.Ordinal))
                            {
                                string standardDownloadUrl = downloadUrl.Replace("TorrServer-gst-linux-", "TorrServer-linux-", StringComparison.Ordinal);
                                Log.Warning("TorrServer GStreamer download failed; trying standard asset: {Asset}", Path.GetFileName(standardDownloadUrl));
                                Bash.Comand($"rm -f {tspath}");
                                success = await Http.DownloadFile(standardDownloadUrl, tspath, timeoutSeconds: 200);
                                if (success)
                                {
                                    downloadUrl = standardDownloadUrl;
                                    desiredAssetMarker = conf.releases + "|" + downloadUrl;
                                }
                                else
                                {
                                    Log.Error("TorrServer standard fallback download failed: {Asset}", Path.GetFileName(standardDownloadUrl));
                                }
                            }
                            if (success)
                            {
                                Bash.Comand($"chmod +x {tspath}");
                                File.WriteAllText(assetMarkerPath, desiredAssetMarker);
                                Log.Information("TorrServer binary downloaded: {Asset}", Path.GetFileName(downloadUrl));
                            }
                            if (!success)
                            {
                                Log.Error("TorrServer binary download failed: {Asset}", Path.GetFileName(downloadUrl));
                                Bash.Comand($"rm -f {tspath}");
                            }
                        }
                    }
                }
                catch (System.Exception ex)
                {
                    Log.Error(ex, "CatchId={CatchId}", "id_h3zt61bu");
                }
            }

            await install();

            if (!File.Exists(tspath))
            {
                await Task.Delay(10_000);
                await install();
            }

            if (conf.checkfile)
            {
                var response = await Http.ResponseHeaders(downloadUrl, timeoutSeconds: 10, allowAutoRedirect: true);
                if (!File.Exists(tspath))
                {
                    Log.Error("TorrServer binary is missing after download attempts: {Asset}", Path.GetFileName(downloadUrl));
                }
                else if (response != null && response.Content.Headers.ContentLength.HasValue && new FileInfo(tspath).Length != response.Content.Headers.ContentLength.Value)
                {
                    File.Delete(tspath);
                    await Task.Delay(10_000);
                    await install();
                }
            }
            #endregion

            if (Environment.OSVersion.Platform != PlatformID.Win32NT &&
                (!File.Exists(tspath) || !VerifyPinnedTorrServerAsset(tspath, downloadUrl)))
            {
                if (File.Exists(tspath))
                    File.Delete(tspath);
                await Task.Delay(1000);
                await install();
            }

            if (Environment.OSVersion.Platform != PlatformID.Win32NT &&
                (!File.Exists(tspath) || !VerifyPinnedTorrServerAsset(tspath, downloadUrl)))
            {
                throw new InvalidDataException(
                    "TorrServer binary failed the pinned SHA-256 check for " + Path.GetFileName(downloadUrl)
                );
            }

            // Never pass a Linux ARMHF ET_EXEC (or another non-Android ELF) to
            // the Android ARM32 PRoot loader. Validate the exact Bionic PIE
            // interpreter immediately before Process.Start, then redownload once.
            if (requireAndroidArm32Asset)
            {
                bool androidBinaryValid = File.Exists(tspath) && VerifyPinnedTorrServerAsset(tspath, downloadUrl) && IsAndroidArm32Binary(tspath);
                if (!androidBinaryValid)
                {
                    Log.Error(
                        "TorrServer ARM32 binary rejected before launch; removing invalid file and retrying Android asset: {Asset}",
                        Path.GetFileName(downloadUrl)
                    );
                    if (File.Exists(tspath))
                        File.Delete(tspath);
                    string assetMarkerPath = Path.Combine(homedir, ".lampa-torrserver-asset");
                    if (File.Exists(assetMarkerPath))
                        File.Delete(assetMarkerPath);
                    await install();
                    androidBinaryValid = File.Exists(tspath) && IsAndroidArm32Binary(tspath);
                }

                if (!androidBinaryValid)
                {
                    Log.Error(
                        "TorrServer was not started: no valid Android ARM32 PIE with /system/bin/linker was downloaded."
                    );
                    return;
                }

                Log.Warning(
                    "TorrServer Android ARM32 ELF verified: ELF32/ET_DYN/EM_ARM, interpreter=/system/bin/linker."
                );
            }

            while (!IsShutdown && File.Exists(tspath))
            {
                if (!CoreInit.Win32NT)
                    await Bash.ComandAsync($"pkill -f ' -p {conf.tsport} '");

                try
                {
                    tsprocess = new Process();
                    tsprocess.StartInfo.UseShellExecute = false;
                    tsprocess.StartInfo.RedirectStandardOutput = true;
                    tsprocess.StartInfo.RedirectStandardError = true;
                    tsprocess.StartInfo.FileName = tspath;
                    tsprocess.StartInfo.Arguments = $"--httpauth -p {conf.tsport} -i 127.0.0.1 -d \"{homedir}\"";

                    tsprocess.Start();

                    tsprocess.OutputDataReceived += (sender, args) => { };
                    tsprocess.ErrorDataReceived += (sender, args) =>
                    {
                        if (!string.IsNullOrWhiteSpace(args.Data))
                            Log.Error("TorrServer stderr: {Message}", args.Data);
                    };
                    tsprocess.BeginOutputReadLine();
                    tsprocess.BeginErrorReadLine();

                    await tsprocess.WaitForExitAsync();
                    Log.Warning("TorrServer process exited with code {ExitCode}", tsprocess.ExitCode);
                }
                catch (Exception ex)
                {
                    Log.Error(ex, "CatchId={CatchId}", "id_7p35pgty");
                }

                await Task.Delay(10_000);
            }
            }
            catch (Exception ex)
            {
                // QueueUserWorkItem(async ...) creates an async-void callback;
                // an exception after an await can terminate the entire Core process.
                Log.Error(ex, "TorrServer startup worker failed; Core will remain available.");
            }
        });
    }
    #endregion

    /// <summary>
    /// Accept only YouROK's Android ARM32 PIE. Linux ARMHF ET_EXEC has the same
    /// ELF class and machine but no Bionic interpreter and crashes this PRoot loader.
    /// </summary>
    static bool IsAndroidArm32Binary(string path)
    {
        try
        {
            using (var stream = File.OpenRead(path))
            using (var reader = new BinaryReader(stream))
            {
                if (stream.Length < 52)
                    return false;

                byte[] ident = reader.ReadBytes(16);
                if (ident.Length != 16 ||
                    ident[0] != 0x7f ||
                    ident[1] != (byte)'E' ||
                    ident[2] != (byte)'L' ||
                    ident[3] != (byte)'F' ||
                    ident[4] != 1 || // ELF32
                    ident[5] != 1)   // little-endian
                    return false;

                stream.Position = 16;
                ushort elfType = reader.ReadUInt16();
                ushort machine = reader.ReadUInt16();
                stream.Position = 28;
                uint programHeaderOffset = reader.ReadUInt32();
                stream.Position = 42;
                ushort programHeaderSize = reader.ReadUInt16();
                ushort programHeaderCount = reader.ReadUInt16();

                if (elfType != 3 || machine != 40 ||
                    programHeaderSize < 32 ||
                    programHeaderCount == 0 || programHeaderCount > 512 ||
                    programHeaderOffset > (ulong)stream.Length)
                    return false;

                for (int index = 0; index < programHeaderCount; index++)
                {
                    long entryOffset = (long)programHeaderOffset + (long)index * programHeaderSize;
                    if (entryOffset < 0 || entryOffset > stream.Length - 32)
                        return false;

                    stream.Position = entryOffset;
                    uint segmentType = reader.ReadUInt32();
                    uint interpreterOffset = reader.ReadUInt32();
                    stream.Position = entryOffset + 16;
                    uint interpreterSize = reader.ReadUInt32();

                    if (segmentType != 3 || interpreterSize == 0 || interpreterSize > 256 ||
                        interpreterOffset > stream.Length - (long)interpreterSize)
                        continue;

                    stream.Position = interpreterOffset;
                    string interpreter = System.Text.Encoding.ASCII
                        .GetString(reader.ReadBytes((int)interpreterSize))
                        .TrimEnd('\0');
                    if (interpreter == "/system/bin/linker")
                        return true;
                }
            }
        }
        catch (Exception ex)
        {
            Log.Warning(ex, "TorrServer Android ARM32 ELF validation failed");
        }

        return false;
    }

    static string ExpectedTorrServerSha256(string release, string assetUrl)
    {
        if (!string.Equals(release, "MatriX.152", StringComparison.Ordinal))
            return null;

        string assetName = Path.GetFileName((assetUrl ?? string.Empty).Split('?')[0]);
        switch (assetName)
        {
            case "TorrServer-android-arm7":
                return "b0268b7394aa070b9272d94314dddc39d986f20dffb7ce582514a301fe15f486";
            case "TorrServer-gst-linux-arm64":
                return "043a27cb8031d600307a536eb8bdb684ba139b05f3c3b0218fcc58798d1c8af2";
            case "TorrServer-linux-arm64":
                return "4c4de4e0a3f3ecf7ad1efe233cf0287043e35381f1caa8a225dfa89a46c4b7d9";
            case "TorrServer-linux-arm7":
                return "f3260c6dd7cc11eb76bc8cbc36b6a89f76d4962d739332eeb1279a361de93165";
            default:
                return null;
        }
    }

    static bool VerifyPinnedTorrServerAsset(string path, string assetUrl)
    {
        string expected = ExpectedTorrServerSha256(conf.releases, assetUrl);
        if (string.IsNullOrEmpty(expected) || !File.Exists(path))
        {
            Log.Error("TorrServer asset has no approved SHA-256 or is missing: {Asset}", Path.GetFileName(assetUrl));
            return false;
        }

        try
        {
            using (var sha = System.Security.Cryptography.SHA256.Create())
            using (var stream = File.OpenRead(path))
            {
                string actual = Convert.ToHexString(sha.ComputeHash(stream)).ToLowerInvariant();
                if (!string.Equals(actual, expected, StringComparison.OrdinalIgnoreCase))
                {
                    Log.Error("TorrServer SHA-256 mismatch for {Asset}", Path.GetFileName(assetUrl));
                    return false;
                }
                return true;
            }
        }
        catch (Exception error)
        {
            Log.Error(error, "TorrServer SHA-256 verification failed for {Asset}", Path.GetFileName(assetUrl));
            return false;
        }
    }

    #region Dispose
    public void Dispose()
    {
        try
        {
            IsShutdown = true;
            tsprocess?.Kill(true);
        }
        catch (System.Exception ex)
        {
            Log.Error(ex, "CatchId={CatchId}", "id_g06k67q3");
        }

        EventListener.UpdateInitFile -= updateConf;
    }
    #endregion

    void updateConf()
    {
        conf = ModuleInvoke.Init("TorrServer", new ModuleConf()
        {
            tsport = 9085,
            releases = "MatriX.152",
            defaultPasswd = string.Empty,
            checkfile = true,
            limit_map = new List<WafLimitRootMap>()
            {
                new("^/ts/", new WafLimitMap { limit = 50, second = 1 })
            }
        });
    }
}
