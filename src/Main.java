public class Main {
    public static void main(String[] args) throws Exception {
        Storage.loadCacheIndex();

        int httpPort = 80;
        int httpsPort = 443;
        int panelPort = 6060;

        if (args.length >= 1) {
            httpPort = Integer.parseInt(args[0]);
        }
        if (args.length >= 2) {
            httpsPort = Integer.parseInt(args[1]);
        }
        if (args.length >= 3) {
            panelPort = Integer.parseInt(args[2]);
        }

        ControlPanel panel = new ControlPanel(panelPort, httpPort, httpsPort);
        panel.start();

        System.out.println("Control panel: http://127.0.0.1:" + panelPort);
        System.out.println("HTTP port: " + httpPort + ", HTTPS port: " + httpsPort);
    }
}
