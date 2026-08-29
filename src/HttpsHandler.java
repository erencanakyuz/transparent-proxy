import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.Socket;

public class HttpsHandler extends Thread {
    static int activeCount = 0;
    static final int MAX_ACTIVE = 60;
    Socket clientSocket;

    public HttpsHandler(Socket clientSocket) {
        this.clientSocket = clientSocket;
    }

    public void run() {
        String clientIp = clientSocket.getInetAddress().getHostAddress();
        String host = "-";
        Socket serverSocket = null;

        if (!enter()) {
            Storage.addLog(clientIp, host, "-", "HTTPS", "BUSY");
            close(clientSocket);
            return;
        }

        try {
            clientSocket.setSoTimeout(8000);
            DataInputStream clientIn = new DataInputStream(clientSocket.getInputStream());
            DataOutputStream clientOut = new DataOutputStream(clientSocket.getOutputStream());

            byte[] firstRecord = readFirstTlsRecord(clientIn);
            if (firstRecord == null) {
                close(clientSocket);
                return;
            }

            host = readSni(firstRecord);
            if (host == null || host.length() == 0) {
                close(clientSocket);
                return;
            }
            host = Storage.cleanHost(host);

            if (Storage.isBlocked(host)) {
                Storage.addLog(clientIp, host, "-", "HTTPS", "BLOCKED");
                close(clientSocket);
                return;
            }

            serverSocket = new Socket();
            serverSocket.connect(new java.net.InetSocketAddress(host, 443), 8000);
            serverSocket.setSoTimeout(8000);
            DataInputStream serverIn = new DataInputStream(serverSocket.getInputStream());
            DataOutputStream serverOut = new DataOutputStream(serverSocket.getOutputStream());

            serverOut.write(firstRecord);
            serverOut.flush();
            Storage.addLog(clientIp, host, "-", "HTTPS", "-");

            Thread t1 = relay(clientIn, serverOut, clientSocket, serverSocket);
            Thread t2 = relay(serverIn, clientOut, serverSocket, clientSocket);
            t1.start();
            t2.start();
            t1.join();
            t2.join();
        } catch (Exception e) {
            Storage.addLog(clientIp, host, "-", "HTTPS", "ERROR");
        } finally {
            close(clientSocket);
            close(serverSocket);
            leave();
        }
    }

    static synchronized boolean enter() {
        if (activeCount >= MAX_ACTIVE) {
            return false;
        }
        activeCount++;
        return true;
    }

    static synchronized void leave() {
        if (activeCount > 0) {
            activeCount--;
        }
    }

    Thread relay(final DataInputStream in, final DataOutputStream out, final Socket a, final Socket b) {
        return new Thread() {
            public void run() {
                byte[] buffer = new byte[8192];
                int read;
                try {
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                        out.flush();
                    }
                } catch (Exception ignore) {
                } finally {
                    close(a);
                    close(b);
                }
            }
        };
    }

    byte[] readFirstTlsRecord(DataInputStream in) throws Exception {
        byte[] header = new byte[5];
        in.readFully(header);

        if ((header[0] & 0xff) != 0x16) {
            return null;
        }

        int len = ((header[3] & 0xff) << 8) | (header[4] & 0xff);
        if (len <= 0 || len > 65535) {
            return null;
        }

        byte[] all = new byte[5 + len];
        System.arraycopy(header, 0, all, 0, 5);
        in.readFully(all, 5, len);
        return all;
    }

    String readSni(byte[] data) throws Exception {
        int pos = 5;
        if (pos >= data.length || (data[pos] & 0xff) != 0x01) {
            return null;
        }

        pos += 4; // handshake type + handshake length
        pos += 2; // TLS version
        pos += 32; // random
        if (pos >= data.length) {
            return null;
        }

        int sessionLen = data[pos] & 0xff;
        pos += 1 + sessionLen;
        if (pos + 2 > data.length) {
            return null;
        }

        int cipherLen = get2(data, pos);
        pos += 2 + cipherLen;
        if (pos >= data.length) {
            return null;
        }

        int compressionLen = data[pos] & 0xff;
        pos += 1 + compressionLen;
        if (pos + 2 > data.length) {
            return null;
        }

        int extensionsLen = get2(data, pos);
        pos += 2;
        int extensionsEnd = pos + extensionsLen;

        while (pos + 4 <= extensionsEnd && pos + 4 <= data.length) {
            int type = get2(data, pos);
            int len = get2(data, pos + 2);
            pos += 4;

            if (type == 0) {
                int listLen = get2(data, pos);
                int p = pos + 2;
                int listEnd = p + listLen;
                while (p + 3 <= listEnd && p + 3 <= data.length) {
                    int nameType = data[p] & 0xff;
                    int nameLen = get2(data, p + 1);
                    p += 3;
                    if (nameType == 0 && p + nameLen <= data.length) {
                        return new String(data, p, nameLen, "UTF-8");
                    }
                    p += nameLen;
                }
                return null;
            }

            pos += len;
        }

        return null;
    }

    int get2(byte[] data, int pos) {
        return ((data[pos] & 0xff) << 8) | (data[pos + 1] & 0xff);
    }

    void close(Socket s) {
        try {
            if (s != null) {
                s.close();
            }
        } catch (Exception ignore) {
        }
    }
}
