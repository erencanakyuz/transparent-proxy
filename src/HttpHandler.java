import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.Socket;
import java.net.URL;
import java.util.Locale;

public class HttpHandler extends Thread {
    Socket clientSocket;
    DataInputStream clientIn;
    DataOutputStream clientOut;

    public HttpHandler(Socket clientSocket) throws Exception {
        this.clientSocket = clientSocket;
        clientIn = new DataInputStream(clientSocket.getInputStream());
        clientOut = new DataOutputStream(clientSocket.getOutputStream());
    }

    public void run() {
        String clientIp = clientSocket.getInetAddress().getHostAddress();
        String domain = "-";
        String path = "-";
        String method = "-";
        String status = "-";
        int serverPort = 80;

        try {
            byte[] headerBytes = readHeader(clientIn);
            if (headerBytes == null) {
                return;
            }

            String header = new String(headerBytes, "ISO-8859-1");
            int firstSpace = header.indexOf(' ');
            int secondSpace = header.indexOf(' ', firstSpace + 1);
            int firstLineEnd = header.indexOf("\r\n");

            if (firstSpace == -1 || secondSpace == -1 || firstLineEnd == -1) {
                sendSimple("400 Bad Request", "Bad Request");
                return;
            }

            method = header.substring(0, firstSpace).trim().toUpperCase();
            String fullPath = header.substring(firstSpace + 1, secondSpace).trim();

            if (fullPath.startsWith("http://") || fullPath.startsWith("https://")) {
                URL url = new URL(fullPath);
                domain = url.getHost();
                if (url.getPort() != -1) {
                    serverPort = url.getPort();
                }
                path = url.getFile();
                if (path == null || path.length() == 0) {
                    path = "/";
                }
            } else {
                String hostHeader = getHeader(header, "Host");
                serverPort = getPort(hostHeader);
                domain = hostHeader;
                path = fullPath;
                if (path.length() == 0) {
                    path = "/";
                }
            }

            domain = Storage.cleanHost(domain);

            if (!method.equals("GET") && !method.equals("HEAD") && !method.equals("OPTIONS") && !method.equals("POST")) {
                status = "405";
                sendSimple("405 Method Not Allowed", "HTTP " + method + " Not Allowed");
                Storage.addLog(clientIp, domain, path, method, status);
                return;
            }

            if (Storage.isBlocked(domain)) {
                status = "401";
                sendSimple("401 Unauthorized", domain + " is filtered");
                Storage.addLog(clientIp, domain, path, method, status);
                return;
            }

            byte[] postBody = new byte[0];
            if (method.equals("POST")) {
                String lenText = getHeader(header, "Content-Length");
                if (lenText.length() > 0) {
                    int len = Integer.parseInt(lenText.trim());
                    postBody = new byte[len];
                    clientIn.readFully(postBody);
                }
            }

            status = forwardRequest(method, header, domain, serverPort, path, postBody);
            Storage.addLog(clientIp, domain, path, method, status);
        } catch (Exception e) {
            Storage.addLog(clientIp, domain, path, method, "ERROR");
        } finally {
            try {
                clientSocket.close();
            } catch (Exception ignore) {
            }
        }
    }

    String forwardRequest(String method, String clientHeader, String domain, int serverPort, String path, byte[] body) throws Exception {
        Socket serverSocket = new Socket(domain, serverPort);
        DataInputStream serverIn = new DataInputStream(serverSocket.getInputStream());
        DataOutputStream serverOut = new DataOutputStream(serverSocket.getOutputStream());

        String cacheKey = null;
        String cacheDate = null;
        File cacheFile = null;

        if (method.equals("GET")) {
            cacheKey = Storage.cacheKey(domain, path);
            cacheDate = Storage.getCacheDate(cacheKey);
            cacheFile = Storage.cacheFile(cacheKey);
            if (cacheDate != null && !cacheFile.exists()) {
                cacheDate = null;
            }
        }

        String request = buildServerRequest(method, clientHeader, domain, serverPort, path, cacheDate);
        serverOut.writeBytes(request);
        if (body != null && body.length > 0) {
            serverOut.write(body);
        }
        serverOut.flush();

        byte[] responseHeaderBytes = readHeader(serverIn);
        if (responseHeaderBytes == null) {
            serverSocket.close();
            return "-";
        }

        String responseHeader = new String(responseHeaderBytes, "ISO-8859-1");
        String status = parseStatus(responseHeader);

        if (method.equals("GET") && status.equals("304") && cacheFile != null && cacheFile.exists()) {
            sendFile(cacheFile);
            serverSocket.close();
            return status;
        }

        String lastModified = getHeader(responseHeader, "Last-Modified");
        FileOutputStream cacheOut = null;
        if (method.equals("GET") && status.equals("200") && lastModified.length() > 0 && cacheFile != null) {
            cacheOut = new FileOutputStream(cacheFile);
            cacheOut.write(responseHeaderBytes);
            Storage.putCacheDate(cacheKey, lastModified);
        }

        clientOut.write(responseHeaderBytes);

        if (!method.equals("HEAD")) {
            stream(serverIn, clientOut, cacheOut);
        }

        if (cacheOut != null) {
            cacheOut.close();
        }
        serverSocket.close();
        return status;
    }

    String buildServerRequest(String method, String clientHeader, String domain, int serverPort, String path, String cacheDate) {
        String out = method + " " + path + " HTTP/1.0\r\n";
        out += "Host: " + domain + (serverPort == 80 ? "" : ":" + serverPort) + "\r\n";

        String[] lines = clientHeader.split("\r\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            String lower = line.toLowerCase(Locale.ROOT);
            if (line.length() == 0) {
                continue;
            }
            if (lower.startsWith("host:")) {
                continue;
            }
            if (lower.startsWith("connection:")) {
                continue;
            }
            if (lower.startsWith("proxy-connection:")) {
                continue;
            }
            if (lower.startsWith("keep-alive:")) {
                continue;
            }
            if (lower.startsWith("if-modified-since:")) {
                continue;
            }
            out += line + "\r\n";
        }

        if (cacheDate != null && cacheDate.length() > 0) {
            out += "If-Modified-Since: " + cacheDate + "\r\n";
        }
        out += "Connection: close\r\n\r\n";
        return out;
    }

    byte[] readHeader(DataInputStream in) throws Exception {
        byte[] arr = new byte[65536];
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

        byte[] out = new byte[count];
        System.arraycopy(arr, 0, out, 0, count);
        return out;
    }

    String getHeader(String header, String name) {
        String[] lines = header.split("\r\n");
        String prefix = name.toLowerCase() + ":";
        for (String line : lines) {
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.startsWith(prefix)) {
                return line.substring(line.indexOf(':') + 1).trim();
            }
        }
        return "";
    }

    int getPort(String hostHeader) {
        int colon = hostHeader.indexOf(':');
        if (colon != -1) {
            try {
                return Integer.parseInt(hostHeader.substring(colon + 1).trim());
            } catch (Exception ignore) {
            }
        }
        return 80;
    }

    String parseStatus(String header) {
        int firstSpace = header.indexOf(' ');
        if (firstSpace == -1 || firstSpace + 4 > header.length()) {
            return "-";
        }
        return header.substring(firstSpace + 1, firstSpace + 4).trim();
    }

    void stream(DataInputStream in, DataOutputStream out, FileOutputStream cacheOut) throws Exception {
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
            if (cacheOut != null) {
                cacheOut.write(buffer, 0, read);
            }
        }
    }

    void sendFile(File file) throws Exception {
        FileInputStream fis = new FileInputStream(file);
        byte[] buffer = new byte[8192];
        int read;
        while ((read = fis.read(buffer)) != -1) {
            clientOut.write(buffer, 0, read);
        }
        fis.close();
    }

    void sendSimple(String code, String text) throws Exception {
        String html = "<html><body><h1>" + Storage.html(text) + "</h1></body></html>";
        byte[] body = html.getBytes("UTF-8");
        clientOut.writeBytes("HTTP/1.1 " + code + "\r\n");
        clientOut.writeBytes("Server: CSE471 Proxy\r\n");
        clientOut.writeBytes("Content-Type: text/html; charset=utf-8\r\n");
        clientOut.writeBytes("Content-Length: " + body.length + "\r\n");
        clientOut.writeBytes("Connection: close\r\n\r\n");
        clientOut.write(body);
    }
}
