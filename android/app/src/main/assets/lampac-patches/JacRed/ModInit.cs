using JacRed.Models.AppConf;
using Shared.Models.AppConf;
using Shared.Models.Events;
using Shared.Models.Module;
using Shared.Models.Module.Interfaces;
using System.Threading;

namespace JacRed
{
    public sealed class TrackerMonitorState
    {
        public bool reachable { get; set; }
        public DateTime checkedAt { get; set; }
        public string message { get; set; }
    }

    public class ModInit : IModuleLoaded
    {
        public static bool IsDispose;
        public static JacRedConf conf;

        public static readonly SemaphoreSlim TrackerMonitorSlots = new SemaphoreSlim(2, 2);
        public static readonly ConcurrentDictionary<string, TrackerMonitorState> TrackerMonitorStates =
            new ConcurrentDictionary<string, TrackerMonitorState>(StringComparer.OrdinalIgnoreCase);

        static async Task CheckTracker(string name, TrackerSettings settings)
        {
            if (settings == null || !settings.enable || !settings.monitor_showdown) return;
            await TrackerMonitorSlots.WaitAsync();
            try
            {
                var proxyManager = new ProxyManager(name, settings);
                string html = await Http.Get(settings.host, timeoutSeconds: 5, proxy: proxyManager.Get(), weblog: false);
                bool reachable = html != null;
                settings.showdown = !reachable;
                TrackerMonitorStates[name] = new TrackerMonitorState
                {
                    reachable = reachable, checkedAt = DateTime.UtcNow,
                    message = reachable ? "Сайт отвечает" : "Нет ответа за 5 секунд"
                };
            }
            catch (System.Exception ex)
            {
                settings.showdown = true;
                TrackerMonitorStates[name] = new TrackerMonitorState
                {
                    reachable = false, checkedAt = DateTime.UtcNow, message = "Ошибка запроса"
                };
                Serilog.Log.Warning(ex, "JacRed tracker monitor failed: {Tracker}", name);
            }
            finally { TrackerMonitorSlots.Release(); }
        }

        public void Loaded(InitspaceModel baseconf)
        {
            IsDispose = false;
            Directory.CreateDirectory("cache/jacred");

            updateConf();
            EventListener.UpdateInitFile += updateConf;

            foreach (var m in conf.limit_map)
                CoreInit.conf.WAF.limit_map.Insert(0, m);

            CoreInit.BaseModValidQueryValueWhiteList.Add("query");

            ThreadPool.QueueUserWorkItem(async _ => await SyncCron.Run());
            ThreadPool.QueueUserWorkItem(async _ => await FileDB.Cron());
            ThreadPool.QueueUserWorkItem(async _ => await FileDB.CronFast());


            ThreadPool.QueueUserWorkItem(async _ =>
            {
                await Task.Delay(TimeSpan.FromSeconds(15));
                while (!IsDispose)
                {
                    try
                    {
                        var current = conf;
                        bool active = current != null && !current.disableJackett &&
                            (current.typesearch == "jackett" || current.merge == "jackett");
                        if (active && current.Jackett != null)
                        {
                            var trackers = new (string name, TrackerSettings settings)[]
                            {
                                ("rutor", current.Jackett.Rutor), ("megapeer", current.Jackett.Megapeer),
                                ("torrentby", current.Jackett.TorrentBy), ("kinozal", current.Jackett.Kinozal),
                                ("nnmclub", current.Jackett.NNMClub), ("bitru", current.Jackett.Bitru),
                                ("toloka", current.Jackett.Toloka), ("rutracker", current.Jackett.Rutracker),
                                ("bigfangroup", current.Jackett.BigFanGroup), ("selezen", current.Jackett.Selezen),
                                ("lostfilm", current.Jackett.Lostfilm), ("anilibria", current.Jackett.Anilibria),
                                ("animelayer", current.Jackett.Animelayer), ("anifilm", current.Jackett.Anifilm)
                            };
                            var checks = new List<Task>();
                            foreach (var item in trackers)
                            {
                                if (item.settings == null) continue;
                                if (!item.settings.enable || !item.settings.monitor_showdown)
                                {
                                    item.settings.showdown = false;
                                    TrackerMonitorStates.TryRemove(item.name, out _);
                                    continue;
                                }
                                checks.Add(CheckTracker(item.name, item.settings));
                            }
                            await Task.WhenAll(checks);
                        }
                    }
                    catch (System.Exception ex)
                    {
                        Serilog.Log.Error(ex, "{Class} {CatchId}", "ModInit", "id_p73el7f6");
                    }
                    await Task.Delay(TimeSpan.FromMinutes(30));
                }
            });
        }

        public void Dispose()
        {
            IsDispose = true;
            EventListener.UpdateInitFile -= updateConf;
        }

        void updateConf()
        {
            conf = ModuleInvoke.Init("JacRed", new JacRedConf()
            {
                typesearch = "webapi",
                webApiHost = "http://ns3bg91xvuqfvq9h.cfhttp.top",
                merge = null,
                disableJackett = true,
                limit_map = new List<WafLimitRootMap>()
                {
                    new("^/api/(v1.0|v2.0)/", new WafLimitMap { limit = 10, second = 1 })
                }
            });

            // Configuration, host or proxy changes invalidate any previous health result.
            TrackerMonitorStates.Clear();
        }
    }
}
