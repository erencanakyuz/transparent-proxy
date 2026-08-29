import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.util.Scanner;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class Storage {
    static Set<String> blockedHosts = Collections.synchronizedSet(new HashSet<String>());
    static Map<String, String> cacheDates = new ConcurrentHashMap<String, String>();
    static Map<String, List<String>> clientLogs = new ConcurrentHashMap<String, List<String>>();
    static List<String> allLogs = Collections.synchronizedList(new ArrayList<String>());

    static String cleanHost(String host) {
        if (host == null) {
            return "";
        }
        host = host.trim().toLowerCase();
        if (host.startsWith("http://")) {
            host = host.substring(7);
        }
        if (host.startsWith("https://")) {
            host = host.substring(8);
        }
        int slash = host.indexOf('/');
        if (slash != -1) {
            host = host.substring(0, slash);
        }
        int colon = host.indexOf(':');
        if (colon != -1) {
            host = host.substring(0, colon);
        }
        return host;
    }

    static void block(String host) {
        host = cleanHost(host);
        if (host.length() > 0) {
            blockedHosts.add(host);
        }
    }

    static boolean isBlocked(String host) {
        host = cleanHost(host);
        synchronized (blockedHosts) {
            for (String blocked : blockedHosts) {
                if (host.equals(blocked) || host.endsWith("." + blocked)) {
                    return true;
                }
            }
        }
        return false;
    }

    static void addLog(String clientIp, String domain, String path, String method, String status) {
        String date = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
        String line = date + ", " + clientIp + ", " + value(domain) + ", " + value(path)
                + ", " + value(method) + ", " + value(status);

        List<String> logs = clientLogs.get(clientIp);
        if (logs == null) {
            logs = Collections.synchronizedList(new ArrayList<String>());
            clientLogs.put(clientIp, logs);
        }
        logs.add(line);
        allLogs.add(line);
    }

    static String value(String s) {
        if (s == null || s.length() == 0) {
            return "-";
        }
        return s;
    }

    static List<String> recentLogs(int max) {
        ArrayList<String> out = new ArrayList<String>();
        synchronized (allLogs) {
            int start = Math.max(0, allLogs.size() - max);
            for (int i = start; i < allLogs.size(); i++) {
                out.add(allLogs.get(i));
            }
        }
        return out;
    }

    static File writeReport(String clientIp) throws Exception {
        new File("reports").mkdirs();
        String safeName = clientIp.replace(':', '_').replace('/', '_').replace('\\', '_');
        File file = new File("reports", safeName + ".txt");
        PrintWriter pw = new PrintWriter(new FileOutputStream(file));

        List<String> logs = clientLogs.get(clientIp);
        if (logs != null) {
            synchronized (logs) {
                for (String line : logs) {
                    pw.println(line);
                }
            }
        }

        pw.close();
        return file;
    }

    static String cacheKey(String domain, String path) throws Exception {
        return URLEncoder.encode(cleanHost(domain) + path, "UTF-8");
    }

    static File cacheFile(String key) {
        new File("cache").mkdirs();
        return new File("cache", key + ".data");
    }

    static String getCacheDate(String key) {
        return cacheDates.get(key);
    }

    static void putCacheDate(String key, String lastModified) {
        if (lastModified != null && lastModified.length() > 0) {
            cacheDates.put(key, lastModified);
            saveCacheIndex();
        }
    }

    static void loadCacheIndex() {
        try {
            File file = new File("cache", "index.txt");
            if (!file.exists()) {
                return;
            }

            Scanner sc = new Scanner(new FileInputStream(file), "UTF-8");
            while (sc.hasNextLine()) {
                String line = sc.nextLine();
                int tab = line.indexOf('\t');
                if (tab != -1) {
                    cacheDates.put(line.substring(0, tab), line.substring(tab + 1));
                }
            }
            sc.close();
        } catch (Exception ignore) {
        }
    }

    static void saveCacheIndex() {
        try {
            new File("cache").mkdirs();
            PrintWriter pw = new PrintWriter(new FileOutputStream(new File("cache", "index.txt")));
            for (String key : cacheDates.keySet()) {
                pw.println(key + "\t" + cacheDates.get(key));
            }
            pw.close();
        } catch (Exception ignore) {
        }
    }

    static String html(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
