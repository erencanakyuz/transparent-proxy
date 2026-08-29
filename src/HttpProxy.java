import java.net.ServerSocket;
import java.net.Socket;

public class HttpProxy extends Thread {
    int port;
    ServerSocket serverSocket;
    boolean active = true;

    public HttpProxy(int port) throws Exception {
        this.port = port;
        serverSocket = new ServerSocket(port);
    }

    public void run() {
        try {
            while (active) {
                Socket client = serverSocket.accept();
                new HttpHandler(client).start();
            }
        } catch (Exception e) {
            if (active) {
                e.printStackTrace();
            }
        }
    }

    public boolean isRunning() {
        return active && serverSocket != null && !serverSocket.isClosed();
    }

    public void stopServer() {
        try {
            active = false;
            serverSocket.close();
        } catch (Exception ignore) {
        }
    }
}
