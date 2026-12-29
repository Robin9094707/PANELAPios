package eu.simplexsmp.adminsuite;

import java.net.InetAddress;
import java.net.UnknownHostException;

/** Keeps admin-supplied download addresses away from the server's own network. */
final class PublicWebsiteHosts {
    private PublicWebsiteHosts() { }
    static boolean publicHost(String host) {
        try {
            for (InetAddress a : InetAddress.getAllByName(host)) {
                byte[] b = a.getAddress();
                if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) return false;
                if (b.length == 4 && ((b[0] & 255) == 100 && (b[1] & 0xC0) == 64 || (b[0] & 255) == 0) || b.length == 16 && (b[0] & 0xFE) == 0xFC) return false;
            }
            return true;
        } catch (UnknownHostException e) { return false; }
    }
}
