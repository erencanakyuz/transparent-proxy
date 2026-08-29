import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.List;

public class ControlPanel extends Thread {
    int panelPort;
    int httpPort;
    int httpsPort;
    ServerSocket serverSocket;
    HttpProxy httpProxy;
    HttpsProxy httpsProxy;
    boolean active = true;
    String message = "Panel started.";

    public ControlPanel(int panelPort, int httpPort, int httpsPort) {
        this.panelPort = panelPort;
        this.httpPort = httpPort;
        this.httpsPort = httpsPort;
    }

    public void run() {
        try {
            serverSocket = new ServerSocket(panelPort);
            while (active) {
                Socket client = serverSocket.accept();
                handle(client);
            }
        } catch (Exception e) {
            if (active) {
                e.printStackTrace();
            }
        }
    }

    void handle(Socket client) {
        try {
            DataInputStream in = new DataInputStream(client.getInputStream());
            DataOutputStream out = new DataOutputStream(client.getOutputStream());
            String header = readHeader(in);
            String target = "/";

            if (header != null && header.startsWith("GET ")) {
                int first = header.indexOf(' ');
                int second = header.indexOf(' ', first + 1);
                target = header.substring(first + 1, second);
            }

            String page = route(target);
            send(out, page);
            client.close();

            if (target.startsWith("/exit")) {
                System.exit(0);
            }
        } catch (Exception e) {
            try {
                client.close();
            } catch (Exception ignore) {
            }
        }
    }

    String route(String target) throws Exception {
        String path = target;
        String query = "";
        int q = target.indexOf('?');
        if (q != -1) {
            path = target.substring(0, q);
            query = target.substring(q + 1);
        }

        if (path.equals("/start")) {
            startProxy();
        } else if (path.equals("/stop")) {
            stopProxy();
        } else if (path.equals("/addfilter")) {
            String host = param(query, "host");
            Storage.block(host);
            message = "Added filter: " + Storage.cleanHost(host);
        } else if (path.equals("/report")) {
            String ip = param(query, "ip");
            File f = Storage.writeReport(ip);
            message = "Report written: " + f.getPath();
        } else if (path.equals("/display")) {
            message = "Filtered hosts displayed below.";
        } else if (path.equals("/about")) {
            return aboutPage();
        } else if (path.equals("/exit")) {
            stopProxy();
            return layout("Exit", "<p>Program is closing.</p>");
        }

        return mainPage();
    }

    void startProxy() {
        try {
            if (httpProxy == null || !httpProxy.isRunning()) {
                httpProxy = new HttpProxy(httpPort);
                httpProxy.start();
            }
            if (httpsProxy == null || !httpsProxy.isRunning()) {
                httpsProxy = new HttpsProxy(httpsPort);
                httpsProxy.start();
            }
            message = "Proxy is running.";
        } catch (Exception e) {
            message = "Start failed: " + e.getMessage();
        }
    }

    void stopProxy() {
        if (httpProxy != null) {
            httpProxy.stopServer();
        }
        if (httpsProxy != null) {
            httpsProxy.stopServer();
        }
        message = "Proxy stopped.";
    }

    boolean proxyRunning() {
        return httpProxy != null && httpProxy.isRunning() && httpsProxy != null && httpsProxy.isRunning();
    }

    String mainPage() {
        String body = "";
        body += "<p><b>Status:</b> " + (proxyRunning() ? "Running" : "Stopped") + "</p>";
        body += "<p><b>Ports:</b> HTTP " + httpPort + ", HTTPS " + httpsPort + ", Panel " + panelPort + "</p>";
        body += "<p><b>Message:</b> " + Storage.html(message) + "</p>";

        body += "<h2>File</h2>";
        body += "<p><a href='/start'>Start</a> | <a href='/stop'>Stop</a> | ";
        body += "<a href='#' onclick=\"var ip=prompt('Client IP'); if(ip){location='/report?ip='+encodeURIComponent(ip);} return false;\">Report</a> | ";
        body += "<a href='#' onclick=\"var h=prompt('Host to filter'); if(h){location='/addfilter?host='+encodeURIComponent(h);} return false;\">Add host to filter</a> | ";
        body += "<a href='/display'>Display current filtered hosts</a> | <a href='/exit'>Exit</a></p>";

        body += "<p>Manual form fallback:</p>";
        body += "<form action='/addfilter' method='get'>";
        body += "<b>Add host to filter:</b> <input name='host'> <button type='submit'>Add</button>";
        body += "</form>";

        body += "<form action='/report' method='get'>";
        body += "<b>Report client IP:</b> <input name='ip'> <button type='submit'>Create TXT</button>";
        body += "</form>";

        body += "<h2>Help</h2>";
        body += "<p><a href='/about'>Developer Information</a></p>";

        body += "<h2>Filtered hosts</h2><ul>";
        synchronized (Storage.blockedHosts) {
            for (String host : Storage.blockedHosts) {
                body += "<li>" + Storage.html(host) + "</li>";
            }
        }
        body += "</ul>";

        body += "<h2>Recent logs</h2><pre>";
        List<String> logs = Storage.recentLogs(20);
        for (String line : logs) {
            body += Storage.html(line) + "\n";
        }
        body += "</pre>";

        return layout("CSE471 Proxy Control Panel", body);
    }

    String aboutPage() {
        String body = "";
        body += "<h2>Developer Information</h2>";
        body += "<p>Name: Eren Can Aky\u00fcz</p>";
        body += "<p>Course: CSE471 Data Communications and Computer Networks</p>";
        body += "<p>Project: Transparent Proxy</p>";
        body += "<p><a href='/'>Back</a></p>";
        return layout("Developer Information", body);
    }

    String layout(String title, String body) {
        return "<!doctype html><html><head><meta charset='utf-8'><title>" + title + "</title>"
                + "<style>body{font-family:Arial,sans-serif;margin:24px;max-width:900px}"
                + "a,button{margin:4px} input{padding:5px} pre{background:#eee;padding:12px;white-space:pre-wrap}"
                + "h1{font-size:24px} h2{font-size:18px;margin-top:22px}</style></head><body>"
                + "<h1>" + title + "</h1>" + body + "</body></html>";
    }

    String readHeader(DataInputStream in) throws Exception {
        byte[] arr = new byte[16000];
        int count = 0;
        int b;
        while ((b = in.read()) != -1) {
            arr[count++] = (byte) b;
            if (count >= 4 && arr[count - 1] == '\n' && arr[count - 2] == '\r'
                    && arr[count - 3] == '\n' && arr[count - 4] == '\r') {
                break;
            }
            if (count == arr.length) {
                break;
            }
        }
        if (count == 0) {
            return null;
        }
        return new String(arr, 0, count, "ISO-8859-1");
    }

    String param(String query, String name) throws Exception {
        String[] parts = query.split("&");
        for (String part : parts) {
            int eq = part.indexOf('=');
            if (eq != -1 && part.substring(0, eq).equals(name)) {
                return URLDecoder.decode(part.substring(eq + 1), "UTF-8");
            }
        }
        return "";
    }

    void send(DataOutputStream out, String html) throws Exception {
        byte[] bytes = html.getBytes("UTF-8");
        out.writeBytes("HTTP/1.1 200 OK\r\n");
        out.writeBytes("Content-Type: text/html; charset=utf-8\r\n");
        out.writeBytes("Content-Length: " + bytes.length + "\r\n");
        out.writeBytes("Connection: close\r\n\r\n");
        out.write(bytes);
    }
}
