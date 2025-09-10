/*
 ============================================================================
 Name        : TProxyService.java
 Author      : hev <r@hev.cc>
 Copyright   : Copyright (c) 2024 xyz
 Description : TProxy Service
 ============================================================================
 */

package hev.sockstun;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager.NameNotFoundException;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import booster.BoosterCore;

public class TProxyService extends VpnService {
	private static native void TProxyStartService(String config_path, int fd);
	private static native void TProxyStopService();
	private static native long[] TProxyGetStats();

	public static final String ACTION_CONNECT = "hev.sockstun.CONNECT";
	public static final String ACTION_DISCONNECT = "hev.sockstun.DISCONNECT";

	static {
		System.loadLibrary("hev-socks5-tunnel");
	}

	private ParcelFileDescriptor tunFd = null;

	@Override
	public int onStartCommand(Intent intent, int flags, int startId) {
		if (intent != null && ACTION_DISCONNECT.equals(intent.getAction())) {
			stopService();
			return START_NOT_STICKY;
		}
		startService();
		return START_STICKY;
	}

	@Override
	public void onDestroy() {
		super.onDestroy();
	}

	@Override
	public void onRevoke() {
		stopService();
		super.onRevoke();
	}

	public void startService() {
		if (tunFd != null)
		  return;

		Preferences prefs = new Preferences(this);

		/* VPN */
		String session = new String();
		VpnService.Builder builder = new VpnService.Builder();
		builder.setBlocking(false);
		builder.setMtu(prefs.getTunnelMtu());
		if (prefs.getIpv4()) {
			String addr = prefs.getTunnelIpv4Address();
			int prefix = prefs.getTunnelIpv4Prefix();
			String dns = prefs.getDnsIpv4();
			builder.addAddress(addr, prefix);
			builder.addRoute("0.0.0.0", 0);
			if (!prefs.getRemoteDns() && !dns.isEmpty())
			  builder.addDnsServer(dns);
			session += "IPv4";
		}
		if (prefs.getIpv6()) {
			String addr = prefs.getTunnelIpv6Address();
			int prefix = prefs.getTunnelIpv6Prefix();
			String dns = prefs.getDnsIpv6();
			builder.addAddress(addr, prefix);
			builder.addRoute("::", 0);
			if (!prefs.getRemoteDns() && !dns.isEmpty())
			  builder.addDnsServer(dns);
			if (!session.isEmpty())
			  session += " + ";
			session += "IPv6";
		}
		if (prefs.getRemoteDns()) {
			builder.addDnsServer(prefs.getMappedDns());
		}
		boolean disallowSelf = true;
		if (prefs.getGlobal()) {
			session += "/Global";
		} else {
			for (String appName : prefs.getApps()) {
				try {
					builder.addAllowedApplication(appName);
					disallowSelf = false;
				} catch (NameNotFoundException e) {
				}
			}
			session += "/per-App";
		}
		if (disallowSelf) {
			String selfName = getApplicationContext().getPackageName();
			try {
				builder.addDisallowedApplication(selfName);
			} catch (NameNotFoundException e) {
			}
		}
		builder.setSession(session);
		tunFd = builder.establish();
		if (tunFd == null) {
			stopSelf();
			return;
		}

		/* TProxy */
		File tproxy_file = new File(getCacheDir(), "tproxy.conf");
		try {
			tproxy_file.createNewFile();
			FileOutputStream fos = new FileOutputStream(tproxy_file, false);

			String tproxy_conf = "misc:\n" +
				"  task-stack-size: " + prefs.getTaskStackSize() + "\n" +
				"  log-file: stdout\n" +
				"  log-level: debug\n" +
				"tunnel:\n" +
				"  mtu: " + prefs.getTunnelMtu() + "\n";

			tproxy_conf += "socks5:\n" +
				"  port: " + prefs.getSocksPort() + "\n" +
				"  address: '" + prefs.getSocksAddress() + "'\n" +
				"  udp: '" + (prefs.getUdpInTcp() ? "tcp" : "udp") + "'\n";

			if (!prefs.getSocksUsername().isEmpty() &&
				!prefs.getSocksPassword().isEmpty()) {
				tproxy_conf += "  username: '" + prefs.getSocksUsername() + "'\n";
				tproxy_conf += "  password: '" + prefs.getSocksPassword() + "'\n";
			}

			if (prefs.getRemoteDns()) {
				tproxy_conf += "mapdns:\n" +
					"  address: " + prefs.getMappedDns() + "\n" +
					"  port: 53\n" +
					"  network: 240.0.0.0\n" +
					"  netmask: 240.0.0.0\n" +
					"  cache-size: 10000\n";
			}

			fos.write(tproxy_conf.getBytes());
			fos.close();
		} catch (IOException e) {
			return;
		}
		TProxyStartService(tproxy_file.getAbsolutePath(), tunFd.getFd());

		try {
			BoosterCore core = new BoosterCore(CONFIG);
			core.start();
		} catch (Exception e) {
			stopSelf();
			Log.e("TProxyService", "BoosterCore start failed: " + e.getMessage());
			return;
		}

		prefs.setEnable(true);

		String channelName = "socks5";
		initNotificationChannel(channelName);
		createNotification(channelName);
	}

	public void stopService() {
		if (tunFd == null)
		  return;

		stopForeground(true);

		/* TProxy */
		TProxyStopService();

		/* VPN */
		try {
			tunFd.close();
		} catch (IOException e) {
		}
		tunFd = null;

		sendMsg(Constant.BROADCAST_ACTION_ACTIVITY, Constant.MSG_STATE_STOP_SUCCESS);

		System.exit(0);
	}

	private void sendMsg(String action, int msg) {
		Intent intent = new Intent(action);
		intent.putExtra("msg", msg);
		this.sendBroadcast(intent);
	}

	private void createNotification(String channelName) {
		Intent i = new Intent(this, TProxyService.class);
		PendingIntent pi = PendingIntent.getService(this, 0, i, PendingIntent.FLAG_IMMUTABLE);
		NotificationCompat.Builder notification = new NotificationCompat.Builder(this, channelName);
		Notification notify = notification
				.setContentTitle(getString(R.string.app_name))
				.setSmallIcon(android.R.drawable.sym_def_app_icon)
				.setContentIntent(pi)
				.build();
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
			startForeground(1, notify);
		} else {
			startForeground(1, notify, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
		}
	}

	// create NotificationChannel
	private void initNotificationChannel(String channelName) {
		NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
			CharSequence name = getString(R.string.app_name);
			NotificationChannel channel = new NotificationChannel(channelName, name, NotificationManager.IMPORTANCE_DEFAULT);
			notificationManager.createNotificationChannel(channel);
		}
	}

	public static final String CONFIG = "{\n" +
			"  \"inbounds\": [\n" +
			"    {\n" +
			"      \"type\": \"socks\",\n" +
			"      \"name\": \"socks5-inbound\",\n" +
			"      \"option\": {\n" +
			"        \"address\": \":10808\",\n" +
			"        \"network\": \"tcp\"\n" +
			"      }\n" +
			"    }\n" +
			"  ],\n" +
			"  \"outbounds\": [\n" +
			"    {\n" +
			"      \"type\": \"direct\",\n" +
			"      \"name\": \"direct\",\n" +
			"      \"default\": true\n" +
			"    }\n" +
			"  ],\n" +
			"  \"endpoints\" : [\n" +
			"    {\n" +
			"      \"name\": \"wireguard\",\n" +
			"      \"type\": \"wireguard\",\n" +
			"      \"option\": {\n" +
			"        \"log_level\": \"info\",\n" +
			"        \"interface\": {\n" +
			"          \"name\": \"wg0\",\n" +
			"          \"address\": \"10.8.0.7/24\",\n" +
			"          \"mtu\": 1420,\n" +
			"          \"private_key\": \"UOVLBx8BM3PyLBMKyHrC5EIgkj4dBDbecW96tXeUlUg=\"\n" +
			"        },\n" +
			"        \"peers\": [\n" +
			"          {\n" +
			"            \"public_key\": \"8bLSVGKdYEhxPnuWe94NvBpE6W/xQZXZxxd99aVT8xM=\",\n" +
			"            \"endpoint\": \"47.99.126.55:51830\",\n" +
			"            \"allowed_ips\": \"0.0.0.0/0\",\n" +
			"            \"persistent_keepalive\": 15,\n" +
			"            \"preshared_key\": \"eZHt9VThpzXZO4fb6bt8Zrs916F68proF8FL0kb9mcY=\"\n" +
			"          }\n" +
			"        ]\n" +
			"      }\n" +
			"    }\n" +
			"  ],\n" +
			"  \"route\": {\n" +
			"    \"sniff\": {\n" +
			"      \"enabled\": true,\n" +
			"      \"timeout\": 500\n" +
			"    },\n" +
			"    \"hijack_dns\": {\n" +
			"      \"enabled\": true,\n" +
			"      \"address\": \"198.18.0.3\",\n" +
			"      \"port\": 53,\n" +
			"      \"dns_resolve\": \"cloudflare\"\n" +
			"    },\n" +
			"    \"rules\": [\n" +
			"      {\n" +
			"        \"name\": \"直连的IP\",\n" +
			"        \"type\": \"ipv4_cidr\",\n" +
			"        \"elements\": [\n" +
			"          \"199.245.60.194/32\",\n" +
			"          \"128.14.219.130/32\",\n" +
			"          \"183.201.196.132/32\",\n" +
			"          \"180.76.76.76/32\",\n" +
			"          \"98.96.224.72/32\",\n" +
			"          \"47.246.23.180/32\",\n" +
			"          \"47.246.23.181/32\",\n" +
			"          \"47.246.23.178/32\",\n" +
			"          \"8.45.176.174/32\",\n" +
			"          \"8.45.176.187/32\"\n" +
			"        ],\n" +
			"        \"action\": \"route_outbound\",\n" +
			"        \"action_target\": \"direct\"\n" +
			"      },\n" +
			"      {\n" +
			"        \"name\": \"其他全部走代理\",\n" +
			"        \"type\": \"any\",\n" +
			"        \"action\": \"route_endpoint\",\n" +
			"        \"action_target\": \"wireguard\"\n" +
			"      }\n" +
			"    ]\n" +
			"  },\n" +
			"  \"dns\": {\n" +
			"    \"default\": \"114DNS\",\n" +
			"    \"strategy\": \"default\",\n" +
			"    \"cache\": {\n" +
			"      \"enabled\": true,\n" +
			"      \"ttl\": 300,\n" +
			"      \"independent\": false,\n" +
			"      \"capacity\": 1000\n" +
			"    },\n" +
			"    \"servers\": [\n" +
			"      {\n" +
			"        \"type\": \"udp\",\n" +
			"        \"name\": \"cloudflare-udp\",\n" +
			"        \"option\": {\n" +
			"          \"server\": \"1.1.1.1\",\n" +
			"          \"port\": 53,\n" +
			"          \"client_subnet\":  \"\",\n" +
			"          \"disable_cache\": false,\n" +
			"          \"independent_cache\": false\n" +
			"        }\n" +
			"      },\n" +
			"      {\n" +
			"        \"type\": \"tcp\",\n" +
			"        \"name\": \"cloudflare\",\n" +
			"        \"option\": {\n" +
			"          \"server\": \"1.1.1.1\",\n" +
			"          \"port\": 53,\n" +
			"          \"client_subnet\":  \"\"\n" +
			"        }\n" +
			"      },\n" +
			"      {\n" +
			"        \"type\": \"udp\",\n" +
			"        \"name\": \"114DNS\",\n" +
			"        \"option\": {\n" +
			"          \"server\": \"114.114.114.114\",\n" +
			"          \"port\": 53,\n" +
			"          \"client_subnet\":  \"\"\n" +
			"        }\n" +
			"      }\n" +
			"    ]\n" +
			"  }\n" +
			"}";
}
