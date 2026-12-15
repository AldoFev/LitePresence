import dev.litepresence.core.Gateway;
import dev.litepresence.core.Sched;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class GatewayTest {
    static class TSched implements Sched {
        final ScheduledThreadPoolExecutor ex = new ScheduledThreadPoolExecutor(1);
        final Map<Runnable, List<ScheduledFuture<?>>> m = new IdentityHashMap<>();

        static Runnable wrap(Runnable r) {
            return () -> {
                try {
                    r.run();
                } catch (Throwable t) {
                    t.printStackTrace();
                    System.exit(3);
                }
            };
        }

        public void post(Runnable r) {
            ex.execute(wrap(r));
        }

        public synchronized void postDelayed(Runnable r, long d) {
            m.computeIfAbsent(r, k -> new ArrayList<>()).add(ex.schedule(wrap(r), d, TimeUnit.MILLISECONDS));
        }

        public synchronized void cancel(Runnable r) {
            List<ScheduledFuture<?>> l = m.remove(r);
            if (l != null) for (ScheduledFuture<?> f : l) f.cancel(false);
        }

        public long now() {
            return System.nanoTime() / 1_000_000;
        }
    }

    public static void main(String[] a) throws Exception {
        final String mode = a[0];
        final int port = Integer.parseInt(a[1]);
        final TSched s = new TSched();
        final List<String> states = new ArrayList<>();
        final CountDownLatch fatal = new CountDownLatch(1);
        final int[] online = {0};
        final CountDownLatch firstOnline = new CountDownLatch(1);
        final CountDownLatch secondOnline = new CountDownLatch(2);

        Gateway g = new Gateway(s, new Gateway.Listener() {
            public void onState(int st, String info) {
                System.out.println("[state] " + st + " " + info);
                synchronized (states) {
                    states.add(st + ":" + info);
                }
                if (st == Gateway.ONLINE) {
                    online[0]++;
                    firstOnline.countDown();
                    secondOnline.countDown();
                }
            }

            public void onFatal(int code, String why) {
                System.out.println("[fatal] " + code + " " + why);
                fatal.countDown();
            }

            public void log(String msg) {
                System.out.println("[log] " + msg);
            }
        }, "ws://127.0.0.1:" + port + "/?v=10&encoding=json");
        g.tune.backoffBase = 100;
        g.tune.backoffMax = 1000;
        g.tune.netDelay = 100;
        g.tune.minInterval = 100;

        String presA = "{\"since\":0,\"activities\":[{\"name\":\"Tés😀t\",\"type\":0}],\"status\":\"online\",\"afk\":true}";
        g.start("TESTTOKEN.abc.def", "desktop");
        if (mode.equals("A")) {
            if (!firstOnline.await(10, TimeUnit.SECONDS)) fail("tidak pernah ONLINE");
            g.setPresence(presA);
            if (!fatal.await(30, TimeUnit.SECONDS)) fail("tidak ada FATAL");
            Thread.sleep(3500); // pastikan tidak menyambung lagi
            int on;
            synchronized (states) {
                on = 0;
                for (String x : states) if (x.startsWith("2:")) on++;
            }
            if (on < 4) fail("ONLINE hanya " + on + "x, seharusnya >= 4 (awal, resume, identify ulang, resume)");
            if (!states.get(states.size() - 1).startsWith("5:")) fail("state akhir bukan FATAL: " + states);
            if (!states.contains("2:Cüt😀e")) fail("nama user dari READY tidak terbaca: " + states);
        } else if (mode.equals("B")) {
            if (!firstOnline.await(10, TimeUnit.SECONDS)) fail("tidak pernah ONLINE");
            if (!secondOnline.await(10, TimeUnit.SECONDS)) fail("tidak pulih setelah zombie");
            Thread.sleep(2500); // beri waktu server memeriksa heartbeat lanjutan setelah resume
        } else if (mode.equals("C")) {
            if (!firstOnline.await(10, TimeUnit.SECONDS)) fail("tidak pernah ONLINE");
            g.tune.presenceGap = 800;
            for (int i = 1; i <= 6; i++) {
                g.setPresence("{\"since\":0,\"activities\":[{\"name\":\"P" + i + "\",\"type\":0}],\"status\":\"online\",\"afk\":true}");
            }
            Thread.sleep(2300);
            g.stop();
            Thread.sleep(800);
        }
        System.out.println("JAVA OK " + mode);
        s.ex.shutdownNow();
        System.exit(0);
    }

    static void fail(String m) {
        System.out.println("JAVA FAIL: " + m);
        System.exit(2);
    }
}
