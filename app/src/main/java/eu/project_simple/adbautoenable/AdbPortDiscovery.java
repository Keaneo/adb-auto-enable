package eu.project_simple.adbautoenable;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.RequiresApi;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Short-lived discovery of connection endpoints on this headset's Wi-Fi interface only. */
public final class AdbPortDiscovery {
    private static final String TLS = "_adb-tls-connect._tcp";
    private static final String LEGACY = "_adb._tcp";
    private static final String TLS_LABEL = "Wireless debugging (TLS)";
    private static final String LEGACY_LABEL = "ADB over TCP/IP";
    private static final int CNXN = 0x4e584e43;
    private static final int AUTH = 0x48545541;
    private static final int STLS = 0x534c5453;
    private static final int VERSION = 0x01000000;
    private static final int HEADER_SIZE = 24;
    private static final long SCAN_TIMEOUT_MS = 4500;

    public static class AdbEndpoint {
        public final String ip;
        public final int port;
        public final String description;

        public AdbEndpoint(String ip, int port, String description) {
            this.ip = ip;
            this.port = port;
            this.description = description;
        }

        public String getConnectCommand() {
            return "adb connect " + ip + ":" + port;
        }

        public String getDisplayAddress() {
            return ip + ":" + port;
        }
    }

    public interface DiscoveryCallback {
        void onEndpointsDiscovered(String ipAddress, List<AdbEndpoint> endpoints, boolean isScanning);
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Scan active;
    private DiscoveryCallback callback;

    public AdbPortDiscovery(Context context) {
        this.context = context.getApplicationContext();
    }

    // Activity lifecycle methods call both entry points on the main thread.
    public void startDiscovery(DiscoveryCallback callback) {
        stopDiscovery();
        this.callback = callback;
        Scan scan = new Scan();
        active = scan;
        scan.worker.execute(scan::start);
    }

    public void stopDiscovery() {
        Scan scan = active;
        active = null;
        callback = null;
        if (scan != null) scan.worker.execute(scan::finish);
    }

    private final class Scan {
        // Serialize network callbacks and teardown. Android may dispatch late events after unregister.
        final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(
                1, new ThreadPoolExecutor.DiscardPolicy());
        final List<Runnable> cleanup = new ArrayList<>();
        final Map<Integer, AdbEndpoint> endpoints = new LinkedHashMap<>();
        final ArrayDeque<NsdServiceInfo> pending = new ArrayDeque<>();
        Network wifi;
        LinkProperties linkProperties;
        InetAddress address;
        NsdManager nsd;

        void start() {
            if (active != this) {
                finish();
                return;
            }
            publish(true);
            worker.schedule(this::finish, SCAN_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
            NetworkRequest request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build();
            ConnectivityManager.NetworkCallback listener = new ConnectivityManager.NetworkCallback() {
                @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
                    worker.execute(() -> selectNetwork(network, properties));
                }

                @Override public void onLost(Network network) {
                    worker.execute(() -> {
                        if (network.equals(wifi)) disconnected();
                    });
                }
            };
            try {
                cm.registerNetworkCallback(request, listener);
                cleanup.add(() -> cm.unregisterNetworkCallback(listener));
            } catch (RuntimeException unavailable) {
                finish();
            }
        }

        void selectNetwork(Network network, LinkProperties properties) {
            if (active != this) return;
            if (wifi != null && !wifi.equals(network)) return;
            linkProperties = properties;
            if (wifi != null) {
                if (!isLocal(address)) disconnected();
                return;
            }
            for (LinkAddress link : properties.getLinkAddresses()) {
                InetAddress ip = link.getAddress();
                if (!(ip instanceof Inet4Address) || ip.isLoopbackAddress() || ip.isLinkLocalAddress()) continue;
                wifi = network;
                address = ip;
                publish(true);

                nsd = context.getSystemService(NsdManager.class);
                if (nsd != null) {
                    browse(TLS);
                    browse(LEGACY);
                }
                // Classic TCP/IP is independent of the adb_wifi_enabled setting and may lack mDNS.
                verify(5555);
                return;
            }
        }

        void disconnected() {
            address = null;
            endpoints.clear();
            finish();
        }

        void browse(String type) {
            NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
                @Override public void onDiscoveryStarted(String s) {}
                @Override public void onDiscoveryStopped(String s) {}
                @Override public void onStartDiscoveryFailed(String s, int error) {}
                @Override public void onStopDiscoveryFailed(String s, int error) {}
                @Override public void onServiceLost(NsdServiceInfo info) {}

                @Override public void onServiceFound(NsdServiceInfo info) {
                    worker.execute(() -> {
                        if (active != Scan.this || !isConnection(info)) return;
                        if (Build.VERSION.SDK_INT >= 34) watch(info);
                        else {
                            // Older Android NSD implementations allow only one resolution at once.
                            pending.add(info);
                            if (pending.size() == 1) resolveNext();
                        }
                    });
                }
            };
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, wifi, worker, listener);
                } else {
                    nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener);
                }
                cleanup.add(() -> nsd.stopServiceDiscovery(listener));
            } catch (RuntimeException unavailable) {
                // Some headset builds disable NSD. The local legacy check can still succeed.
            }
        }

        @RequiresApi(34)
        void watch(NsdServiceInfo info) {
            NsdManager.ServiceInfoCallback listener = new NsdManager.ServiceInfoCallback() {
                private int port;

                @Override public void onServiceInfoCallbackRegistrationFailed(int error) {}
                @Override public void onServiceInfoCallbackUnregistered() {}
                @Override public void onServiceLost() {
                    if (endpoints.remove(port) != null) publish(true);
                    port = 0;
                }
                @Override public void onServiceUpdated(NsdServiceInfo resolved) {
                    if (!isConnection(resolved) || resolved.getHostAddresses().stream().noneMatch(Scan.this::isLocal)) {
                        onServiceLost();
                        return;
                    }
                    if (port != resolved.getPort()) onServiceLost();
                    port = resolved.getPort();
                    verify(port);
                }
            };
            try {
                nsd.registerServiceInfoCallback(info, worker, listener);
                cleanup.add(() -> nsd.unregisterServiceInfoCallback(listener));
            } catch (RuntimeException unavailable) {
                // A service may have disappeared while its details were being requested.
            }
        }

        @SuppressWarnings("deprecation") // API 30–33 lack registerServiceInfoCallback.
        void resolveNext() {
            if (active != this || pending.isEmpty()) return;
            try {
                nsd.resolveService(pending.element(), new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo service, int error) {
                        worker.execute(() -> resolved(null));
                    }

                    @Override public void onServiceResolved(NsdServiceInfo service) {
                        worker.execute(() -> resolved(service));
                    }

                    private void resolved(NsdServiceInfo service) {
                        if (active != Scan.this) return;
                        pending.remove();
                        if (service != null && isConnection(service) && isLocal(service.getHost())) {
                            verify(service.getPort());
                        }
                        resolveNext();
                    }
                });
            } catch (RuntimeException unavailable) {
                pending.remove();
                worker.execute(this::resolveNext);
            }
        }

        boolean isConnection(NsdServiceInfo service) {
            if (Build.VERSION.SDK_INT >= 33 && service.getNetwork() != null
                    && !wifi.equals(service.getNetwork())) return false;
            return isConnectionType(service.getServiceType());
        }

        boolean isLocal(InetAddress host) {
            // Some versions of NSD only return an IPv6 record. It must be on this same link.
            return linkProperties.getLinkAddresses().stream().anyMatch(link -> link.getAddress().equals(host));
        }

        void verify(int port) {
            if (active != this || port < 1 || port > 65535 || endpoints.containsKey(port)) return;
            // Bind and connect to the same local address. Never connect to a host supplied by mDNS.
            try (Socket socket = new Socket()) {
                socket.bind(new InetSocketAddress(address, 0));
                socket.connect(new InetSocketAddress(address, port), 300);
                socket.setSoTimeout(350);
                String kind = identifyAdb(socket);
                if (kind == null) return;
                endpoints.put(port, new AdbEndpoint(address.getHostAddress(), port, kind));
                publish(true);
            } catch (IOException | SecurityException unavailable) {
                // A cached service advertisement does not guarantee a live listener.
            }
        }

        void publish(boolean scanning) {
            String ip = address == null ? null : address.getHostAddress();
            List<AdbEndpoint> snapshot = new ArrayList<>(endpoints.values());
            snapshot.sort((a, b) -> Boolean.compare(TLS_LABEL.equals(b.description), TLS_LABEL.equals(a.description)));
            main.post(() -> {
                if (active != this) return;
                DiscoveryCallback target = callback;
                if (!scanning) {
                    active = null;
                    callback = null;
                }
                target.onEndpointsDiscovered(ip, snapshot, scanning);
            });
        }

        void finish() {
            for (Runnable action : cleanup) {
                try { action.run(); }
                catch (RuntimeException ignored) { } // Registration failed or Android already stopped it.
            }
            cleanup.clear();
            worker.shutdownNow();
            if (active == this) publish(false);
        }
    }

    static boolean isConnectionType(String type) {
        if (type == null) return false;
        String normalized = type.toLowerCase(Locale.ROOT).replaceFirst("^\\.", "").replaceFirst("(\\.local)?\\.?$", "");
        return TLS.equals(normalized) || LEGACY.equals(normalized);
    }

    // A TCP accept alone could be an unrelated app. Exchange only the initial ADB transport
    // greeting and stop before authentication, pairing or any shell command.
    private static String identifyAdb(Socket socket) throws IOException {
        byte[] banner = "host::".getBytes(StandardCharsets.US_ASCII);
        int checksum = 0;
        for (byte value : banner) checksum += value;
        byte[] greeting = ByteBuffer.allocate(HEADER_SIZE + banner.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(CNXN).putInt(VERSION).putInt(256 * 1024)
                .putInt(banner.length).putInt(checksum).putInt(~CNXN).put(banner).array();
        socket.getOutputStream().write(greeting);
        byte[] reply = new byte[HEADER_SIZE];
        new DataInputStream(socket.getInputStream()).readFully(reply);
        return classifyReply(reply);
    }

    static String classifyReply(byte[] reply) {
        if (reply == null || reply.length != HEADER_SIZE) return null;
        ByteBuffer header = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
        int command = header.getInt();
        int arg0 = header.getInt();
        int arg1 = header.getInt();
        int length = header.getInt();
        if (header.getInt(20) != ~command) return null;
        if (command == STLS && arg0 >= VERSION && arg1 == 0 && length == 0) return TLS_LABEL;
        if (command == AUTH && arg0 == 1 && arg1 == 0 && length == 20) return LEGACY_LABEL;
        if (command == CNXN && arg0 >= VERSION && arg1 >= 4096 && length > 0 && length <= 4096) return LEGACY_LABEL;
        return null;
    }
}
