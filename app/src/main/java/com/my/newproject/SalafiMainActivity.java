package com.my.newproject;

import android.animation.*;
import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.*;
import android.net.*;
import android.os.*;
import android.text.*;
import android.text.style.*;
import android.util.*;
import android.view.*;
import android.view.View.*;
import android.view.animation.*;
import android.webkit.*;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.*;
import androidx.annotation.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import java.io.*;
import java.text.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;
import org.tensorflow.lite.*;

public class SalafiMainActivity extends AppCompatActivity {
	
	private WebView webview1;
	
	@Override
	protected void onCreate(Bundle _savedInstanceState) {
		super.onCreate(_savedInstanceState);
		webview1 = new WebView(this);
		setContentView(webview1);
		initialize(_savedInstanceState);
		initializeLogic();
	}
	
	private void initialize(Bundle _savedInstanceState) {
		
		webview1.getSettings().setJavaScriptEnabled(true);
		webview1.getSettings().setSupportZoom(true);
		
		webview1.setWebViewClient(new WebViewClient() {
			@Override
			public void onPageStarted(WebView _param1, String _param2, Bitmap _param3) {
				final String _url = _param2;
				
				super.onPageStarted(_param1, _param2, _param3);
			}
			
			@Override
			public void onPageFinished(WebView _param1, String _param2) {
				final String _url = _param2;
				
				super.onPageFinished(_param1, _param2);
			}
		});
	}
	
	private void initializeLogic() {
		// ============================================================
		// THE SALAFI KILLER - UNIFIED MAIN ACTIVITY + IN-APP UPDATER
		// ============================================================
		
		if (android.os.Build.VERSION.SDK_INT >= 21) {
			android.view.Window w = getWindow();
			w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
			| android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
			w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
			w.setStatusBarColor(android.graphics.Color.TRANSPARENT);
			w.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
		}
		if (android.os.Build.VERSION.SDK_INT >= 30) {
			getWindow().setDecorFitsSystemWindows(false);
		} else {
			getWindow().getDecorView().setSystemUiVisibility(
			android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
			| android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
			| android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
			);
		}
		if (android.os.Build.VERSION.SDK_INT >= 29) {
			getWindow().setNavigationBarContrastEnforced(false);
			getWindow().setStatusBarContrastEnforced(false);
		}
		if (android.os.Build.VERSION.SDK_INT >= 28) {
			getWindow().getAttributes().layoutInDisplayCutoutMode =
			android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
		}
		
		android.webkit.WebView foundWebView = null;
		android.view.View rootView = getWindow().getDecorView();
		java.util.ArrayList<android.view.View> pendingViews = new java.util.ArrayList<android.view.View>();
		pendingViews.add(rootView);
		
		while (!pendingViews.isEmpty()) {
			android.view.View current = pendingViews.remove(0);
			if (current instanceof android.webkit.WebView) {
				foundWebView = (android.webkit.WebView) current;
				break;
			}
			if (current instanceof android.view.ViewGroup) {
				android.view.ViewGroup group = (android.view.ViewGroup) current;
				for (int i = 0; i < group.getChildCount(); i++) {
					pendingViews.add(group.getChildAt(i));
				}
			}
		}
		
		if (foundWebView == null) {
			android.widget.Toast.makeText(SalafiMainActivity.this, "لم يتم العثور على WebView", android.widget.Toast.LENGTH_LONG).show();
			return;
		}
		
		final android.webkit.WebView webview1 = foundWebView;
		final String[] cachedUpdate = new String[]{"", ""};
		final boolean[] lastDnsActiveState = new boolean[]{false};
		final boolean[] isDownloadingApk = new boolean[]{false};
		
		RemoteControlManager.syncWithFirebase(SalafiMainActivity.this);
		
		android.webkit.WebSettings ws = webview1.getSettings();
		ws.setJavaScriptEnabled(true);
		ws.setDomStorageEnabled(true);
		ws.setAllowFileAccess(true);
		ws.setAllowContentAccess(false);
		if (android.os.Build.VERSION.SDK_INT >= 16) {
			ws.setAllowFileAccessFromFileURLs(false);
			ws.setAllowUniversalAccessFromFileURLs(false);
		}
		
		webview1.setWebViewClient(new android.webkit.WebViewClient() {
			@Override
			public boolean shouldOverrideUrlLoading(android.webkit.WebView view, String url) {
				try {
					if (url != null && (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("whatsapp:"))) {
						android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url));
						i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
						startActivity(i);
						return true;
					}
				} catch (Exception ignored) {}
				return false;
			}
		});
		
		webview1.addJavascriptInterface(new Object() {
			
			private boolean checkPrivateDnsFamilyActive() {
				try {
					String mode = android.provider.Settings.Global.getString(getContentResolver(), "private_dns_mode");
					String spec = android.provider.Settings.Global.getString(getContentResolver(), "private_dns_specifier");
					if ("hostname".equalsIgnoreCase(mode)
					&& spec != null
					&& spec.trim().toLowerCase().contains("family.cloudflare-dns.com")) {
						return true;
					}
					if (android.os.Build.VERSION.SDK_INT >= 28) {
						android.net.ConnectivityManager cm =
						(android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
						if (cm != null) {
							android.net.Network activeNet = cm.getActiveNetwork();
							if (activeNet != null) {
								android.net.LinkProperties lp = cm.getLinkProperties(activeNet);
								if (lp != null && lp.isPrivateDnsActive()) {
									String host = lp.getPrivateDnsServerName();
									if (host != null && host.trim().toLowerCase().contains("family.cloudflare-dns.com")) {
										return true;
									}
								}
							}
						}
					}
					return false;
				} catch (Exception ignored) {
					return false;
				}
			}
			
			@android.webkit.JavascriptInterface
			public String getUserId() {
				return RemoteControlManager.getUniqueUserId(SalafiMainActivity.this);
			}
			
			@android.webkit.JavascriptInterface
			public int getAppVersionCode() {
				return RemoteControlManager.getRealVersionCode(SalafiMainActivity.this);
			}
			
			@android.webkit.JavascriptInterface
			public boolean isDeviceOwnerApp() {
				return DeviceOwnerController.isDeviceOwner(SalafiMainActivity.this);
			}
			
			@android.webkit.JavascriptInterface
			public boolean isVisualGuardEnabled() {
				try {
					android.content.SharedPreferences prefs = getSharedPreferences("killer_control", MODE_PRIVATE);
					return prefs.getBoolean("visual_guard_enabled", false);
				} catch (Exception e) {
					return false;
				}
			}
			
			@android.webkit.JavascriptInterface
			public void setVisualGuardEnabled(final boolean enabled) {
				try {
					android.content.SharedPreferences prefs = getSharedPreferences("killer_control", MODE_PRIVATE);
					prefs.edit().putBoolean("visual_guard_enabled", enabled).commit();
				} catch (Exception ignored) {}
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						android.widget.Toast.makeText(
						SalafiMainActivity.this,
						enabled ? "تم تفعيل مراقبة الصور والفيديوهات (تجريبي)" : "تم إيقاف مراقبة الصور والفيديوهات",
						android.widget.Toast.LENGTH_SHORT
						).show();
					}
				});
			}
			
			@android.webkit.JavascriptInterface
			public void showToast(final String msg) {
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						android.widget.Toast.makeText(SalafiMainActivity.this, msg, android.widget.Toast.LENGTH_SHORT).show();
					}
				});
			}
			
			@android.webkit.JavascriptInterface
			public void copyDnsFamily() {
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
						cm.setPrimaryClip(android.content.ClipData.newPlainText("DNS_FAMILY", "family.cloudflare-dns.com"));
						android.widget.Toast.makeText(SalafiMainActivity.this, "تم نسخ عنوان DNS Family في الحافظة بنجاح", android.widget.Toast.LENGTH_SHORT).show();
					}
				});
			}
			
			@android.webkit.JavascriptInterface
			public void openPrivateDnsSettings() {
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						try {
							startActivity(new android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS));
						} catch (Exception e) {
							try {
								startActivity(new android.content.Intent(android.provider.Settings.ACTION_SETTINGS));
							} catch (Exception ignored) {}
						}
					}
				});
			}
			
			@android.webkit.JavascriptInterface
			public void copyUserId() {
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						String uid = RemoteControlManager.getUniqueUserId(SalafiMainActivity.this);
						android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
						cm.setPrimaryClip(android.content.ClipData.newPlainText("UserID", uid));
						android.widget.Toast.makeText(SalafiMainActivity.this, "تم نسخ معرف جهازك: " + uid, android.widget.Toast.LENGTH_SHORT).show();
					}
				});
			}
			
			@android.webkit.JavascriptInterface
			public void requestPauseSupport() {
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						String uid = RemoteControlManager.getUniqueUserId(SalafiMainActivity.this);
						android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
						cm.setPrimaryClip(android.content.ClipData.newPlainText("UserID", uid));
						android.widget.Toast.makeText(SalafiMainActivity.this, "تم نسخ معرف جهازك (" + uid + ") — يرجى تقديم سبب واضح للدعم الفني", android.widget.Toast.LENGTH_LONG).show();
					}
				});
			}
			
			@android.webkit.JavascriptInterface
			public void openUrl(final String rawUrl) {
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						try {
							if (rawUrl == null || rawUrl.trim().isEmpty()) {
								android.widget.Toast.makeText(SalafiMainActivity.this, "الرابط غير متاح حالياً", android.widget.Toast.LENGTH_SHORT).show();
								return;
							}
							String target = rawUrl.trim();
							if (!target.startsWith("http://") && !target.startsWith("https://") && !target.startsWith("whatsapp:")) {
								target = "https://" + target;
							}
							android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(target));
							intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
							startActivity(intent);
						} catch (Exception e) {
							android.widget.Toast.makeText(SalafiMainActivity.this, "تعذر فتح الرابط: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
						}
					}
				});
			}
			
			@android.webkit.JavascriptInterface
			public String getCachedUpdateUrl() { return cachedUpdate[0]; }
			
			@android.webkit.JavascriptInterface
			public String getCachedUpdateMsg() { return cachedUpdate[1]; }
			
			// ============================================================
			// تحديث التطبيق من داخل نفسه عبر PackageInstaller.Session
			// ============================================================
			@android.webkit.JavascriptInterface
			public void downloadAndInstallUpdate(final String apkUrl) {
				if (apkUrl == null || apkUrl.trim().isEmpty()) {
					showToast("رابط التحديث غير متاح");
					return;
				}
				if (isDownloadingApk[0]) {
					showToast("جاري تحميل التحديث بالفعل...");
					return;
				}
				
				if (DeviceOwnerController.isDeviceOwner(SalafiMainActivity.this)) {
					SilentUpdater.downloadAndInstall(SalafiMainActivity.this, apkUrl, "", new SilentUpdater.UpdateCallback() {
						@Override
						public void onStatus(final String msg) {
							showToast(msg);
						}
						@Override
						public void onError(final String err) {
							showToast(err);
						}
					});
					return;
				}
				
				if (android.os.Build.VERSION.SDK_INT >= 26) {
					if (!getPackageManager().canRequestPackageInstalls()) {
						runOnUiThread(new Runnable() {
							@Override
							public void run() {
								android.widget.Toast.makeText(SalafiMainActivity.this,
								"يرجى السماح لتطبيقنا بتثبيت التحديثات ثم الضغط على تحديث الآن مرة أخرى",
								android.widget.Toast.LENGTH_LONG).show();
								try {
									android.content.Intent i = new android.content.Intent(
									android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
									android.net.Uri.parse("package:" + getPackageName()));
									startActivity(i);
								} catch (Exception ignored) {}
							}
						});
						return;
					}
				}
				
				isDownloadingApk[0] = true;
				new Thread(new Runnable() {
					@Override
					public void run() {
						java.net.HttpURLConnection conn = null;
						android.content.pm.PackageInstaller.Session session = null;
						try {
							String target = apkUrl.trim();
							if (!target.startsWith("http://") && !target.startsWith("https://")) {
								target = "https://" + target;
							}
							java.net.URL url = new java.net.URL(target);
							conn = (java.net.HttpURLConnection) url.openConnection();
							conn.setInstanceFollowRedirects(true);
							conn.setConnectTimeout(15000);
							conn.setReadTimeout(30000);
							conn.connect();
							
							int code = conn.getResponseCode();
							if (code != 200) {
								throw new Exception("HTTP " + code);
							}
							
							final int totalLen = conn.getContentLength();
							java.io.InputStream in = conn.getInputStream();
							
							android.content.pm.PackageInstaller pi = getPackageManager().getPackageInstaller();
							android.content.pm.PackageInstaller.SessionParams sp =
							new android.content.pm.PackageInstaller.SessionParams(
							android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
							int sessionId = pi.createSession(sp);
							session = pi.openSession(sessionId);
							
							java.io.OutputStream out = session.openWrite("thesalafikiller_update.apk", 0, -1);
							byte[] buf = new byte[16384];
							int read;
							long downloaded = 0;
							int lastPct = -1;
							
							while ((read = in.read(buf)) != -1) {
								out.write(buf, 0, read);
								downloaded += read;
								if (totalLen > 0) {
									final int pct = (int) ((downloaded * 100L) / totalLen);
									if (pct != lastPct && (pct % 3 == 0 || pct == 100)) {
										lastPct = pct;
										runOnUiThread(new Runnable() {
											@Override
											public void run() {
												try {
													webview1.evaluateJavascript("onUpdateProgress(" + pct + ")", null);
												} catch (Exception ignored) {}
											}
										});
									}
								}
							}
							
							session.fsync(out);
							out.close();
							in.close();
							
							android.content.Intent intent = new android.content.Intent(SalafiMainActivity.this, SalafiMainActivity.class);
							intent.setAction("com.my.newproject.INSTALL_COMPLETE");
							int flags = android.os.Build.VERSION.SDK_INT >= 31
							? android.app.PendingIntent.FLAG_MUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT
							: android.app.PendingIntent.FLAG_UPDATE_CURRENT;
							android.app.PendingIntent pendingIntent =
							android.app.PendingIntent.getActivity(SalafiMainActivity.this, sessionId, intent, flags);
							
							session.commit(pendingIntent.getIntentSender());
							
							runOnUiThread(new Runnable() {
								@Override
								public void run() {
									try {
										webview1.evaluateJavascript("onUpdateProgress(100)", null);
									} catch (Exception ignored) {}
									android.widget.Toast.makeText(SalafiMainActivity.this,
									"اكتمل التحميل، اضغط تثبيت لإتمام التحديث",
									android.widget.Toast.LENGTH_LONG).show();
								}
							});
						} catch (final Exception e) {
							if (session != null) {
								try { session.abandon(); } catch (Exception ignored) {}
							}
							runOnUiThread(new Runnable() {
								@Override
								public void run() {
									try {
										webview1.evaluateJavascript("onUpdateFailed()", null);
									} catch (Exception ignored) {}
									android.widget.Toast.makeText(SalafiMainActivity.this,
									"تعذر التثبيت الداخلي، جاري فتح الرابط في المتصفح...",
									android.widget.Toast.LENGTH_SHORT).show();
									openUrl(apkUrl);
								}
							});
						} finally {
							isDownloadingApk[0] = false;
							if (conn != null) conn.disconnect();
						}
					}
				}).start();
			}
			
			// ============================================================
			// جسر التحكم في التطبيقات وقفل السنة وكود المشرف الديناميكي
			// ============================================================
			@android.webkit.JavascriptInterface
			public String getInstalledAppsJson() {
				org.json.JSONArray arr = new org.json.JSONArray();
				try {
					android.content.pm.PackageManager pm = getPackageManager();
					android.content.Intent mainIntent = new android.content.Intent(android.content.Intent.ACTION_MAIN, null);
					mainIntent.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
					java.util.List<android.content.pm.ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
					
					java.util.ArrayList<org.json.JSONObject> list = new java.util.ArrayList<org.json.JSONObject>();
					java.util.HashSet<String> seen = new java.util.HashSet<String>();
					String myPkg = getPackageName();
					
					for (android.content.pm.ResolveInfo ri : apps) {
						if (ri.activityInfo == null) continue;
						String pkg = ri.activityInfo.packageName;
						if (pkg == null || pkg.equals(myPkg) || seen.contains(pkg)) continue;
						if (SheikhPolicyManager.isCallOrEmergencyPackage(pkg)) continue;
						seen.add(pkg);
						
						String label = ri.loadLabel(pm) != null ? ri.loadLabel(pm).toString() : pkg;
						org.json.JSONObject obj = new org.json.JSONObject();
						obj.put("name", label);
						obj.put("pkg", pkg);
						list.add(obj);
					}
					
					java.util.Collections.sort(list, new java.util.Comparator<org.json.JSONObject>() {
						@Override
						public int compare(org.json.JSONObject a, org.json.JSONObject b) {
							return a.optString("name", "").compareToIgnoreCase(b.optString("name", ""));
						}
					});
					
					for (org.json.JSONObject o : list) arr.put(o);
				} catch (Exception ignored) {}
				return arr.toString();
			}
			
			@android.webkit.JavascriptInterface
			public String getSelfPolicyStateJson() {
				org.json.JSONObject res = new org.json.JSONObject();
				try {
					android.content.SharedPreferences policyPrefs =
					getSharedPreferences("sheikh_policy_store", MODE_PRIVATE);
					android.content.SharedPreferences ctrlPrefs =
					getSharedPreferences("killer_control", MODE_PRIVATE);
					
					boolean locked = SheikhPolicyManager.isSelfSettingsLocked(SalafiMainActivity.this);
					long remMs = SheikhPolicyManager.getRemainingSelfLockMs(SalafiMainActivity.this);
					long remDays = remMs > 0 ? Math.max(1L, remMs / (24L * 3600000L)) : 0L;
					
					res.put("locked", locked);
					res.put("remainingDays", remDays);
					res.put("globalLimitMin", policyPrefs.getInt("global_limit_min", 0));
					res.put("globalCycleHours", policyPrefs.getInt("global_cycle_hours", 24));
					
					org.json.JSONObject appsObj = new org.json.JSONObject(policyPrefs.getString("apps_rules_json", "{}"));
					
					// === [إضافة العدّاد الحي] حقن used_minutes في كل قاعدة تطبيق ===
					java.util.Iterator<String> keys = appsObj.keys();
					while (keys.hasNext()) {
						String encKey = keys.next();
						org.json.JSONObject rule = appsObj.optJSONObject(encKey);
						if (rule == null) continue;
						String realPkg = encKey.replace("_DOT_", ".");
						long usedMin = SheikhPolicyManager.getAppUsedMs(SalafiMainActivity.this, realPkg) / 60000L;
						rule.put("used_minutes", usedMin);
					}
					
					res.put("appsRules", appsObj);
					res.put("supervisorCode", ctrlPrefs.getString("supervisor_code", ""));
				} catch (Exception ignored) {}
				return res.toString();
			}
			
			@android.webkit.JavascriptInterface
			public boolean saveSelfGlobalLimit(int limitMinutes, int cycleHours) {
				return SheikhPolicyManager.saveSelfGlobalLimit(SalafiMainActivity.this, limitMinutes, cycleHours);
			}
			
			@android.webkit.JavascriptInterface
			public boolean saveSelfAppRule(String pkg, boolean blocked, int limitMinutes, int cycleHours) {
				return SheikhPolicyManager.saveSelfAppRule(SalafiMainActivity.this, pkg, blocked, limitMinutes, cycleHours);
			}
			
			// === [جديد] حفظ وقفل تطبيق واحد فقط ===
			@android.webkit.JavascriptInterface
			public boolean saveAndLockSingleApp(String pkg, boolean blocked, int limitMin, int cycleHours,
			int startH, int startM, int endH, int endM,
			boolean useTimeWindow, boolean lockForYear) {
				return SheikhPolicyManager.saveAndLockSingleApp(
				SalafiMainActivity.this, pkg, blocked, limitMin, cycleHours,
				startH, startM, endH, endM, useTimeWindow, lockForYear
				);
			}
			
			@android.webkit.JavascriptInterface
			public void lockSelfSettingsForOneYear() {
				SheikhPolicyManager.activateSelfCommitmentLock(SalafiMainActivity.this, SheikhPolicyManager.MIN_SELF_LOCK_MS);
			}
			
			@android.webkit.JavascriptInterface
			public void saveSupervisorCode(final String code) {
				try {
					final String clean = code == null ? "" : code.trim();
					RemoteControlManager.setSubGroupId(SalafiMainActivity.this, clean);
					runOnUiThread(new Runnable() {
						@Override
						public void run() {
							android.widget.Toast.makeText(
							SalafiMainActivity.this,
							clean.isEmpty() ? "تم فصل الجهاز عن المشرف" : "تم الربط بالمشرف (" + clean + ") بنجاح",
							android.widget.Toast.LENGTH_SHORT
							).show();
						}
					});
				} catch (Exception ignored) {}
			}
			
			@android.webkit.JavascriptInterface
			public String getSystemStatus() {
				boolean service = false;
				boolean admin = false;
				boolean battery = true;
				boolean notifications = true;
				
				try {
					String enabledServices = android.provider.Settings.Secure.getString(
					getContentResolver(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
					if (enabledServices != null) {
						String lower = enabledServices.toLowerCase();
						String pkg = getPackageName().toLowerCase();
						if (lower.contains(pkg) && lower.contains("myaccessibilityservice")) service = true;
					}
				} catch (Exception ignored) {}
				
				try {
					android.app.admin.DevicePolicyManager dpm = (android.app.admin.DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
					android.content.ComponentName adminComponent = new android.content.ComponentName(SalafiMainActivity.this, com.drmohammed.antiporn.AdminReceiver.class);
					admin = dpm.isAdminActive(adminComponent);
				} catch (Exception ignored) {}
				
				if (android.os.Build.VERSION.SDK_INT >= 23) {
					try {
						android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
						battery = pm.isIgnoringBatteryOptimizations(getPackageName());
					} catch (Exception e) { battery = false; }
				}
				
				if (android.os.Build.VERSION.SDK_INT >= 33) {
					try {
						notifications = checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED;
					} catch (Exception e) { notifications = false; }
				}
				
				final boolean dnsActive = checkPrivateDnsFamilyActive();
				if (dnsActive && !lastDnsActiveState[0]) {
					runOnUiThread(new Runnable() {
						@Override
						public void run() {
							android.widget.Toast.makeText(SalafiMainActivity.this, "تم التفعيل بنجاح", android.widget.Toast.LENGTH_SHORT).show();
						}
					});
				}
				lastDnsActiveState[0] = dnsActive;
				
				boolean paused = RemoteControlManager.isRemotelyPaused(SalafiMainActivity.this);
				boolean visualGuard = isVisualGuardEnabled();
				
				return "{"
				+ "\"service\":" + service
				+ ",\"dns\":" + dnsActive
				+ ",\"admin\":" + admin
				+ ",\"battery\":" + battery
				+ ",\"notifications\":" + notifications
				+ ",\"paused\":" + paused
				+ ",\"visualGuard\":" + visualGuard
				+ "}";
			}
			
			@android.webkit.JavascriptInterface
			public void activateProtection() {
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						try {
							startActivity(new android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
						} catch (Exception ignored) {}
					}
				});
			}
			
			@android.webkit.JavascriptInterface
			public void requestDeviceAdmin() {
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						try {
							android.app.admin.DevicePolicyManager dpm = (android.app.admin.DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
							android.content.ComponentName adminComponent = new android.content.ComponentName(SalafiMainActivity.this, com.drmohammed.antiporn.AdminReceiver.class);
							if (!dpm.isAdminActive(adminComponent)) {
								android.content.Intent intent = new android.content.Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
								intent.putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent);
								intent.putExtra(android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION, "لحماية الجهاز من المحتوى الضار");
								startActivity(intent);
							} else {
								android.widget.Toast.makeText(SalafiMainActivity.this, "مسؤول الجهاز مفعّل بنجاح", android.widget.Toast.LENGTH_SHORT).show();
							}
						} catch (Exception ignored) {}
					}
				});
			}
			
			@android.webkit.JavascriptInterface
			public void requestBatteryExemption() {
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						if (android.os.Build.VERSION.SDK_INT < 23) return;
						try {
							android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
							if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
								android.content.Intent intent = new android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
								intent.setData(android.net.Uri.parse("package:" + getPackageName()));
								startActivity(intent);
							} else {
								android.widget.Toast.makeText(SalafiMainActivity.this, "استثناء البطارية مفعّل بنجاح", android.widget.Toast.LENGTH_SHORT).show();
							}
						} catch (Exception ignored) {}
					}
				});
			}
			
			@android.webkit.JavascriptInterface
			public void requestNotificationPermission() {
				runOnUiThread(new Runnable() {
					@Override
					public void run() {
						if (android.os.Build.VERSION.SDK_INT >= 33) {
							try {
								if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
									requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 101);
								} else {
									android.widget.Toast.makeText(SalafiMainActivity.this, "الإشعارات مفعّلة بنجاح", android.widget.Toast.LENGTH_SHORT).show();
								}
							} catch (Exception ignored) {}
						} else {
							android.widget.Toast.makeText(SalafiMainActivity.this, "الإشعارات مفعّلة بنجاح", android.widget.Toast.LENGTH_SHORT).show();
						}
					}
				});
			}
			
		}, "AndroidBridge");
		
		webview1.addJavascriptInterface(new AdbJsBridge(SalafiMainActivity.this, webview1), "AdbNative");
		
		// تحميل الواجهة من assets/ui.html مع دعم التحديث الفوري من الخارج عبر UiUpdateManager
		String htmlFallback = "";
		try {
			java.io.InputStream is = getAssets().open("ui.html");
			java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(is, "UTF-8"));
			StringBuilder sb = new StringBuilder();
			String line;
			while ((line = br.readLine()) != null) sb.append(line).append("\n");
			br.close();
			htmlFallback = sb.toString();
		} catch (Exception ignored) {}
		
		UiUpdateManager.loadBestUi(SalafiMainActivity.this, webview1, htmlFallback);
		UiUpdateManager.syncUiInBackground(SalafiMainActivity.this, webview1);
		
		// ============================================================
		// فحص التحديث المرن من Firebase (يدعم الاستهداف اليدوي و force_show)
		// ============================================================
		new Thread(new Runnable() {
			@Override
			public void run() {
				java.net.HttpURLConnection conn = null;
				try {
					java.net.URL url = new java.net.URL(
					"https://private-d338e-default-rtdb.firebaseio.com/killer_salafi_guard/app_update_config.json");
					conn = (java.net.HttpURLConnection) url.openConnection();
					conn.setRequestMethod("GET");
					conn.setConnectTimeout(6000);
					conn.setReadTimeout(6000);
					
					if (conn.getResponseCode() == 200) {
						java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(conn.getInputStream(), "UTF-8"));
						StringBuilder sb = new StringBuilder();
						String line;
						while ((line = br.readLine()) != null) sb.append(line);
						br.close();
						
						String raw = sb.toString().trim();
						if (!raw.isEmpty() && !raw.equals("null")) {
							org.json.JSONObject cfg = new org.json.JSONObject(raw);
							boolean enabled = cfg.optBoolean("enabled", false);
							boolean forceShow = cfg.optBoolean("force_show", false);
							int minVersion = cfg.optInt("version_code", 0);
							final String apkUrl = cfg.optString("apk_url", "").trim();
							final String message = cfg.optString("message", "يتوفر تحديث جديد للتطبيق").trim();
							String targetUsers = cfg.optString("target_users", "all").trim();
							String targetPackages = cfg.optString("target_packages", "all").trim();
							
							String myUid = RemoteControlManager.getUniqueUserId(SalafiMainActivity.this);
							String myPkg = getPackageName();
							int myVer = RemoteControlManager.getRealVersionCode(SalafiMainActivity.this);
							
							boolean userMatched = targetUsers.equalsIgnoreCase("all")
							|| ("," + targetUsers.replace(" ", "") + ",").contains("," + myUid + ",");
							boolean pkgMatched = targetPackages.equalsIgnoreCase("all")
							|| ("," + targetPackages.replace(" ", "") + ",").contains("," + myPkg + ",");
							boolean versionShouldUpdate = forceShow || (minVersion > myVer);
							
							if (enabled && !apkUrl.isEmpty() && userMatched && pkgMatched && versionShouldUpdate) {
								cachedUpdate[0] = apkUrl;
								cachedUpdate[1] = message;
								runOnUiThread(new Runnable() {
									@Override
									public void run() {
										try {
											String js = "showUpdate(" + org.json.JSONObject.quote(apkUrl) + "," + org.json.JSONObject.quote(message) + ")";
											webview1.evaluateJavascript(js, null);
										} catch (Exception ignored) {}
									}
								});
							}
						}
					}
				} catch (Exception ignored) {
				} finally {
					if (conn != null) conn.disconnect();
				}
			}
		}).start();
	}
	
}
