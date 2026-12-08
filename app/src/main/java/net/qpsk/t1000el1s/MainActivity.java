package net.qpsk.t1000el1s;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import net.qpsk.t1000el1s.l1s.L1sDecoder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
* T1000-E L1S設定アプリ。
*
* SenseCAP T1000-E用カスタムMeshtasticファームウェア（QZSSみちびきL1S
* 災危通報受信）の設定と受信確認を行う専用アプリ。通常のMeshtastic
* 利用は公式アプリで行い、本アプリはL1S設定・受信状態確認・デバッグ
* 記録に絞る運用を想定している。
*
* L1S設定はPositionConfig.gps_attempt_timeにマジック値 0x4C53xxxx
* として埋め込む（カスタムファームとの取り決め）。低16bit:
* bit0-7 1回の受信時間（分）
* bit8 USB給電中は常時受信
* bit9-12 投稿先チャネル番号
* bit13 Debug有効（Raw表示・重複排除無効化をファームへ通知）
* bit14 能動的受信トリガ（1分枠の即時受信開始）
*/
public class MainActivity extends Activity {
static final UUID SERVICE = UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd");
static final UUID TO_RADIO = UUID.fromString("f75c76d2-129e-4dad-a1dd-7866124401e7");
static final UUID FROM_RADIO = UUID.fromString("2c55e69e-4993-11ed-b878-0242ac120002");
static final UUID FROM_NUM = UUID.fromString("ed9da18c-a800-4f66-a670-aa7547e34453");
static final UUID LOG_RADIO = UUID.fromString("5a3d6e49-06e6-4423-9944-e9de8cdf9547");
static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

// gps_attempt_time マジック値のビット定義
static final long MAGIC = 0x4c53L;
static final int BIT_USB_CONT = 1 << 8;
static final int BIT_DEBUG = 1 << 13;
static final int BIT_ACTIVE_TRIGGER = 1 << 14;

// ---- UI ----
TextView statusView; // 接続状態
TextView channelListView; // チャネル一覧
TextView satelliteView; // 受信状態・衛星情報
TextView logView; // 受信ログ（デコード済み）
TextView rawView; // Rawパケット（Debug時のみ表示）
LinearLayout rawSection;
CheckBox enableCheck; // L1S受信 有効/無効
CheckBox usbCheck; // USB給電中は常時受信
CheckBox debugCheck; // Debug有効
EditText minutesIn; // L1S監視間隔: 1回の受信時間（分）
EditText intervalIn; // GPS監視間隔（秒）
EditText channelIn; // 投稿先チャネル番号
EditText channelNameIn; // 新規チャネル名
Button activeButton; // 能動的受信（1分枠）

// ---- BLE / ノード状態 ----
BluetoothAdapter adapter;
BluetoothGatt gatt;
BluetoothGattCharacteristic toRadio, fromRadio;
long myNode = 0;
byte[] positionConfigRaw = null;
final Map<Integer, String> channels = new TreeMap<>();
final List<BluetoothDevice> found = new ArrayList<>();
LinearLayout deviceList;
final Handler handler = new Handler(Looper.getMainLooper());
boolean connected = false;
BluetoothDevice lastDevice = null;
boolean manualDisconnect = false;
boolean configComplete = false;
boolean wantConfigSent = false;
boolean gattBusy = false;
boolean drainPending = false;
int reconnectAttempts = 0;
boolean activeReceiving = false;
long activeUntilMs = 0;

// ---- ログ記録 ----
final StringBuilder logBuffer = new StringBuilder();
final StringBuilder rawBuffer = new StringBuilder();
final Set<String> seenPayloads = new HashSet<>(); // 非Debug時の表示重複排除
final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.JAPAN);
final SimpleDateFormat fileFmt = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.JAPAN);

@Override protected void onCreate(Bundle b) {
super.onCreate(b);
buildUi();
adapter = BluetoothAdapter.getDefaultAdapter();
requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN,
Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION}, 1);
ensureBluetoothOn();
}

// ================= UI構築 =================
void buildUi() {
ScrollView scroll = new ScrollView(this);
LinearLayout root = new LinearLayout(this);
root.setOrientation(LinearLayout.VERTICAL);
int pad = dp(16);
root.setPadding(pad, pad, pad, pad);
scroll.addView(root);

title(root, "T1000-E L1S設定");
note(root, "みちびきL1S災危通報（MT43/MT44）の設定と受信確認を行う専用アプリです。"
+ "通常のMeshtastic利用は公式アプリで行い、本アプリはL1S設定・受信状態の確認に使ってください。");

// --- 接続 ---
section(root, "接続");
statusView = text(root, "未接続");
note(root, "BLE接続は1アプリずつです。公式アプリが接続中の場合、本アプリからは接続できません"
+ "（強制切断はAndroidの仕様上できません）。その場合は公式アプリ側を切断してから再試行してください。");
Button scan = button(root, "T1000-E（Meshtasticノード）をスキャン");
scan.setOnClickListener(v -> startScan());
deviceList = new LinearLayout(this);
deviceList.setOrientation(LinearLayout.VERTICAL);
root.addView(deviceList);
Button reconnect = button(root, "前回のノードへ再接続する");
reconnect.setOnClickListener(v -> reconnectLast());
Button disconnect = button(root, "BLE接続を切断する（スマホ側の接続状態を解放）");
note(root, "スマホ側でBLE接続中状態が残ると、スキャンにノードが出てこず再接続できないことがあります。" + "その場合は「前回のノードへ再接続する」でアドレス指定接続を試すか、切断ボタンで接続状態を解放してください。" + "予期せず切断された場合は自動で再接続を試みます。");
disconnect.setOnClickListener(v -> disconnect());

// --- L1S設定 ---
section(root, "L1S設定");
enableCheck = check(root, "みちびきL1S災危通報を受信する");
note(root, "有効にすると、T1000-EのGNSSモジュールでQZSS（みちびき）追尾とL1S信号の受信を開始し、"
+ "災危通報（MT43）・DCX（MT44）を下記の投稿先チャネルへ投稿します。無効にすると通常のMeshtasticノードとして動作します。");
usbCheck = check(root, "USB給電中は常時受信する");
note(root, "USB給電中はバッテリーを気にせず連続受信します。バッテリー駆動時は下記の受信時間・間隔で間欠受信になります。");
label(root, "L1S監視間隔：1回の受信時間（分）");
minutesIn = input(root, "例：5");
note(root, "1回の受信でGNSSを起動し続ける時間です。長くするほど災危通報を取りこぼしにくくなりますが、消費電力が増えます。");
label(root, "GPS監視間隔：GPS更新間隔（秒）");
intervalIn = input(root, "例：300");
note(root, "GPSを起動する周期です。常時受信になる条件は「USB給電中（上のチェックON）」または"
+ "「1回の受信時間（分×60秒）≧ GPS更新間隔（秒）」のどちらかを満たすことです。"
+ "例：受信時間5分・更新間隔300秒なら常時受信、受信時間1分・更新間隔600秒なら10分に1分だけ受信します。");
label(root, "災危通報の投稿先チャネル番号（1〜7）");
channelIn = input(root, "例：1");
note(root, "通常の会話チャネルを汚さないよう、L1S専用のセカンダリチャネルを指定するのがおすすめです。");
channelListView = text(root, "チャネル一覧：（接続後に表示されます）");
label(root, "新規セカンダリチャネル名");
channelNameIn = input(root, "例：QZSS-L1S");
Button addCh = button(root, "チャネルを作成して投稿先にする");
addCh.setOnClickListener(v -> createChannel());
Button save = button(root, "L1S設定をノードへ保存する");
save.setOnClickListener(v -> saveL1s(false));

// --- 受信状態 ---
section(root, "受信状態・衛星情報");
satelliteView = text(root, "まだ受信状態を取得していません。接続後、ノードからのL1SSTAT（デバッグログ経由、約1分ごと）か、"
+ "下の能動的受信で確認できます。");
activeButton = button(root, "能動的受信を開始する（1分枠）");
note(root, "ボタンを押すと、設定周期にかかわらず今すぐ1分間の受信を開始します。"
+ "受信中は衛星PRN・MT43/MT44受信数などの状態をここに表示します。空が見える場所で試してください。");
activeButton.setOnClickListener(v -> startActiveReception());

// --- 受信ログ ---
section(root, "受信ログ（デコード済み）");
note(root, "受信した災危通報・DCXは日本語に展開して表示します。"
+ "Debug無効時は、同じ内容の繰り返し（約24秒周期の再送）は表示を省略します。");
logView = text(root, "");
logView.setTextIsSelectable(true);
Button clearLog = button(root, "受信ログを消去する");
clearLog.setOnClickListener(v -> { logBuffer.setLength(0); seenPayloads.clear(); logView.setText("");});

// --- デバッグ ---
section(root, "デバッグ");
debugCheck = check(root, "Debugを有効にする（Rawパケット表示・重複排除の無効化）");
note(root, "有効にすると、受信したRawパケット（生テキスト）とノードのデバッグログを表示・記録します。"
+ "あわせてファームウェアへ通知し、重複排除を無効化します（同じ災危通報の再送も毎回投稿・表示されます）。"
+ "設定の保存が必要です。");
rawSection = new LinearLayout(this);
rawSection.setOrientation(LinearLayout.VERTICAL);
rawSection.setVisibility(View.GONE);
root.addView(rawSection);
rawView = text(rawSection, "");
rawView.setTextIsSelectable(true);
rawView.setTypeface(Typeface.MONOSPACE);
rawView.setTextSize(11);
Button saveRaw = button(root, "Rawログをファイルに保存する");
saveRaw.setOnClickListener(v -> saveRawLog());
Button shareRaw = button(root, "Rawログを共有する");
shareRaw.setOnClickListener(v -> shareRawLog());
debugCheck.setOnCheckedChangeListener((v, on) ->
rawSection.setVisibility(on? View.VISIBLE: View.GONE));

setContentView(scroll);
}

int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density);}
void title(LinearLayout r, String s) {
TextView t = text(r, s); t.setTextSize(22); t.setTypeface(Typeface.DEFAULT_BOLD);
}
void section(LinearLayout r, String s) {
TextView t = text(r, s);
t.setTextSize(17); t.setTypeface(Typeface.DEFAULT_BOLD);
t.setTextColor(Color.rgb(0x1a, 0x5c, 0x2e));
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
lp.topMargin = dp(20); lp.bottomMargin = dp(4);
t.setLayoutParams(lp);
}
void label(LinearLayout r, String s) {
TextView t = text(r, s); t.setTypeface(Typeface.DEFAULT_BOLD);
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
lp.topMargin = dp(12);
t.setLayoutParams(lp);
}
void note(LinearLayout r, String s) {
TextView t = text(r, s); t.setTextSize(12); t.setTextColor(Color.DKGRAY);
}
TextView text(LinearLayout r, String s) { TextView t = new TextView(this); t.setText(s); r.addView(t); return t;}
Button button(LinearLayout r, String s) { Button t = new Button(this); t.setText(s); r.addView(t); return t;}
CheckBox check(LinearLayout r, String s) { CheckBox t = new CheckBox(this); t.setText(s); r.addView(t); return t;}
EditText input(LinearLayout r, String hint) {
EditText t = new EditText(this); t.setHint(hint);
t.setInputType(InputType.TYPE_CLASS_NUMBER);
r.addView(t); return t;
}
void ui(Runnable r) { handler.post(r);}
void setStatus(String s) { ui(() -> statusView.setText(s));}
void toast(String s) { ui(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show());}
String now() { return timeFmt.format(new Date());}

/** 受信ログ（デコード済み）へ追記。新しいものを上に表示。 */
void appendLog(String s) {
String line = "[" + now() + "] " + s;
logBuffer.insert(0, line + "\n");
ui(() -> logView.setText(logBuffer.toString()));
}
/** Rawログへ追記・記録（Debug時のみ表示）。 */
void appendRaw(String s) {
String line = "[" + now() + "] " + s;
rawBuffer.append(line).append("\n");
if (debugCheck!= null && debugCheck.isChecked()) {
ui(() -> rawView.setText(rawBuffer.toString()));
}
}

// ================= Bluetooth =================
/** 起動時Bluetooth切換え：OFFなら有効化リクエストを出す。 */
void ensureBluetoothOn() {
if (adapter == null) { setStatus("この端末はBluetooth非対応です"); return;}
if (!adapter.isEnabled()) {
setStatus("BluetoothがOFFです。有効化してください");
try {
startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
} catch (Exception e) {
appendRaw("[ble] Bluetooth有効化リクエスト失敗: " + e.getMessage());
}
}
}

void startScan() {
ensureBluetoothOn();
if (adapter == null ||!adapter.isEnabled()) return;
found.clear(); ui(() -> deviceList.removeAllViews());
ScanFilter f = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build();
try {
adapter.getBluetoothLeScanner().startScan(List.of(f),
new ScanSettings.Builder().build(), scanCallback);
} catch (SecurityException e) {
setStatus("Bluetooth権限が許可されていません");
return;
}
setStatus("スキャン中…（公式アプリ接続中のノードは見つからないことがあります）");
handler.postDelayed(() -> {
try { adapter.getBluetoothLeScanner().stopScan(scanCallback);} catch (Exception ignored) {}
}, 10000);
}
final ScanCallback scanCallback = new ScanCallback() {
@Override public void onScanResult(int t, ScanResult r) {
BluetoothDevice d = r.getDevice();
if (found.stream().noneMatch(x -> x.getAddress().equals(d.getAddress()))) {
found.add(d);
ui(() -> { Button b = new Button(MainActivity.this); b.setText((d.getName() == null ? "(名前なし)" : d.getName()) + " " + d.getAddress()); b.setOnClickListener(v -> connect(d)); deviceList.addView(b); });

}
}
@Override public void onScanFailed(int errorCode) {
setStatus("スキャン失敗（コード " + errorCode + "）");
}
};

void connect(BluetoothDevice d) {
manualDisconnect = false;
reconnectAttempts = 0;
lastDevice = d;
getSharedPreferences("ble", MODE_PRIVATE).edit().putString("lastAddress", d.getAddress()).apply();
closeGatt();
setStatus("接続中: " + (d.getName() == null? d.getAddress(): d.getName()));
try {
gatt = d.connectGatt(this, false, gattCallback);
} catch (SecurityException e) {
setStatus("Bluetooth権限が許可されていません");
}
}
/** 明示的切断: disconnect+closeでノード側の接続状態を解放する。 */
/** アドレス指定で前回のノードへ直接接続（スキャンに出ない場合用）。 */
void reconnectLast() {
String addr = getSharedPreferences("ble", MODE_PRIVATE).getString("lastAddress", null);
if (addr == null || adapter == null) { toast("前回の接続先が記録されていません。スキャンしてください"); return; }
try { connect(adapter.getRemoteDevice(addr)); }
catch (Exception e) { setStatus("再接続失敗: " + e.getMessage()); }
}
void disconnect() {
manualDisconnect = true;
if (gatt == null) {
// Activity再生成等でGATT参照を失った場合: アドレス指定で掴み直してから切断し、スマホ側の接続状態を解放する
String addr = getSharedPreferences("ble", MODE_PRIVATE).getString("lastAddress", null);
if (addr != null && adapter != null) {
try {
BluetoothGatt g = adapter.getRemoteDevice(addr).connectGatt(this, false, gattCallback);
gatt = g;
handler.postDelayed(() -> { closeGatt(); setStatus("切断しました（接続状態を解放）"); }, 2000);
setStatus("接続状態を解放しています…");
return;
} catch (Exception ignored) {}
}
}
closeGatt();
setStatus("切断しました（再接続するにはスキャンから選び直してください）");
appendRaw("[ble] 明示的に切断しました");
}
void closeGatt() {
if (gatt != null) {
try { gatt.disconnect(); } catch (Exception ignored) {}
try { gatt.close(); } catch (Exception ignored) {}
gatt = null;
}
connected = false;
configComplete = false;
}
@Override protected void onDestroy() {
manualDisconnect = true;
closeGatt();
super.onDestroy();
}

final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
@Override public void onConnectionStateChange(BluetoothGatt g, int st, int newState) {
if (newState == BluetoothProfile.STATE_CONNECTED) {
connected = true;
reconnectAttempts = 0;
g.discoverServices();
} else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
connected = false;
appendRaw("[ble] 切断 status=" + st);
if (gatt == g) { try { g.close(); } catch (Exception ignored) {} gatt = null; }
if (!manualDisconnect && lastDevice != null && reconnectAttempts < 10) {
reconnectAttempts++;
setStatus("切断されました。自動再接続します（" + reconnectAttempts + "回目）…");
handler.postDelayed(() -> {
if (!manualDisconnect && !connected && lastDevice != null) {
try { gatt = lastDevice.connectGatt(MainActivity.this, false, gattCallback); }
catch (SecurityException e) { setStatus("Bluetooth権限が許可されていません"); }
}
}, 3000);
} else if (!manualDisconnect) {
setStatus("切断されました。再接続できませんでした。公式アプリ等が接続を掴んでいないか確認し、スキャンから選び直してください");
}
}
}
@Override public void onServicesDiscovered(BluetoothGatt g, int st) {
BluetoothGattService svc = g.getService(SERVICE);
if (svc == null) { setStatus("Meshtasticサービスが見つかりません"); return;}
toRadio = svc.getCharacteristic(TO_RADIO);
fromRadio = svc.getCharacteristic(FROM_RADIO);
setStatus("接続済み。設定を読み取り中…");
wantConfigSent = false;
g.requestMtu(512);
// descriptor書き込みのコールバックが来ない場合のフォールバック
handler.postDelayed(() -> { if (connected && !wantConfigSent) requestConfig(); }, 4000);
// GATT操作は同時1つまで。descriptor書き込み完了を待って次へ進む。
enableNotify(g, FROM_NUM);
}
@Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) {
gattBusy = false;
appendRaw("[ble] descriptor write status=" + st);
if (FROM_NUM.equals(d.getCharacteristic().getUuid())) {
enableNotify(g, LOG_RADIO);
return;
}
requestConfig();
}
@Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int st) {
gattBusy = false;
if (drainPending) { drainPending = false; drainFromRadio(); }
appendRaw("[ble] write status=" + st);
}
@Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int st) {
gattBusy = false;
if (FROM_RADIO.equals(c.getUuid())) onFromRadioValue(c.getValue());
if (drainPending) { drainPending = false; drainFromRadio(); }
}
@Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
if (FROM_NUM.equals(c.getUuid())) drainFromRadio();
else if (LOG_RADIO.equals(c.getUuid())) {
String line = parseLogRecord(c.getValue());
appendRaw("[debug] " + line);
if (line.contains("L1SSTAT")) updateSatelliteView(line);
}
}
};

void requestConfig() {
if (wantConfigSent) return;
wantConfigSent = true;
appendRaw("[ble] 設定ダンプを要求");
writeToRadio(varintField(3, 12345)); // ToRadio.want_config_id
for (int i = 1; i <= 60; i++) handler.postDelayed(MainActivity.this::drainFromRadio, i * 500L);
}
void enableNotify(BluetoothGatt g, UUID uuid) {
BluetoothGattService svc = g.getService(SERVICE);
if (svc == null) return;
BluetoothGattCharacteristic c = svc.getCharacteristic(uuid);
if (c == null) return;
g.setCharacteristicNotification(c, true);
BluetoothGattDescriptor d = c.getDescriptor(CCCD);
if (d!= null) {
d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
g.writeDescriptor(d);
}
}

synchronized void drainFromRadio() {
if (gatt == null || fromRadio == null) return;
try { gatt.readCharacteristic(fromRadio);} catch (Exception ignored) {}
}
void onFromRadioValue(byte[] v) {
if (v == null || v.length == 0) return;
handleFromRadio(v);
handler.postDelayed(this::drainFromRadio, 30);
}
void writeToRadio(byte[] v) {
if (gatt == null || toRadio == null) { toast("ノードに接続されていません"); return;}
toRadio.setValue(v);
toRadio.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
gattBusy = true;
if (!gatt.writeCharacteristic(toRadio)) {
gattBusy = false;
handler.postDelayed(() -> writeToRadio(v), 300);
}
}

// ================= protobuf wire helpers =================
static byte[] varint(long v) {
ByteArrayOutputStream o = new ByteArrayOutputStream();
while (true) { int b = (int) (v & 0x7f); v >>>= 7; if (v == 0) { o.write(b); break;} o.write(b | 0x80);}
return o.toByteArray();
}
static byte[] varintField(int field, long v) { return concat(varint(field << 3), varint(v));}
static byte[] bytesField(int field, byte[] v) { return concat(varint((field << 3) | 2), varint(v.length), v);}
static byte[] concat(byte[]... parts) {
ByteArrayOutputStream o = new ByteArrayOutputStream();
for (byte[] p: parts) o.write(p, 0, p.length);
return o.toByteArray();
}
static class Reader {
final byte[] b; int pos;
Reader(byte[] b) { this.b = b;}
boolean has() { return pos < b.length;}
long varint() { long v = 0; int s = 0; while (pos < b.length) { int c = b[pos++] & 0xff; v |= (long) (c & 0x7f) << s; if ((c & 0x80) == 0) break; s += 7;} return v;}
byte[] bytes() { int n = (int) varint(); byte[] out = Arrays.copyOfRange(b, pos, Math.min(b.length, pos + n)); pos += n; return out;}
void skip(int wire) {
switch (wire) {
case 0: varint(); break;
case 2: bytes(); break;
case 5: pos += 4; break;
case 1: pos += 8; break;
default: pos = b.length;
}
}
}

// ================= FromRadio処理 =================
void handleFromRadio(byte[] v) {
Reader r = new Reader(v);
while (r.has()) {
long tag = r.varint(); int field = (int) (tag >> 3); int wire = (int) (tag & 7);
if (wire!= 2) { r.skip(wire); continue;}
byte[] payload = r.bytes();
switch (field) {
case 2: handlePacket(payload); break; // packet
case 3: handleMyInfo(payload); break; // my_info
case 5: handleConfig(payload); break; // config
case 10: handleChannel(payload); break; // channel
default: break;
}
}
}

void handleMyInfo(byte[] v) {
Reader r = new Reader(v);
while (r.has()) { long tag = r.varint(); int f = (int) (tag >> 3); int w = (int) (tag & 7);
if (f == 1 && w == 0) myNode = r.varint(); else r.skip(w);}
setStatus("接続済み（ノード!" + Long.toHexString(myNode) + "）");
}

void handleConfig(byte[] v) {
Reader r = new Reader(v);
while (r.has()) { long tag = r.varint(); int f = (int) (tag >> 3); int w = (int) (tag & 7);
if (w!= 2) { r.skip(w); continue;}
byte[] p = r.bytes();
if (f == 2) { positionConfigRaw = p; showPosition(p);} // Config.position
}
}

void showPosition(byte[] v) {
long attempt = 0, interval = 0;
Reader r = new Reader(v);
while (r.has()) { long tag = r.varint(); int f = (int) (tag >> 3); int w = (int) (tag & 7);
if (w!= 0) { r.skip(w); continue;}
long val = r.varint();
if (f == 6) attempt = val; else if (f == 5) interval = val;
}
final long a = attempt, iv = interval;
ui(() -> {
boolean active = (a >> 16) == MAGIC;
enableCheck.setChecked(active);
usbCheck.setChecked((a & BIT_USB_CONT)!= 0);
debugCheck.setChecked((a & BIT_DEBUG)!= 0);
minutesIn.setText(String.valueOf(a & 0xff));
intervalIn.setText(String.valueOf(iv));
channelIn.setText(String.valueOf((a >> 9) & 0xf));
});
appendRaw("[config] gps_attempt_time=0x" + Long.toHexString(a) + " gps_update_interval=" + iv + "s");
}

void handleChannel(byte[] v) {
int index = -1; String name = ""; int role = 0;
Reader r = new Reader(v);
while (r.has()) { long tag = r.varint(); int f = (int) (tag >> 3); int w = (int) (tag & 7);
if (f == 1 && w == 0) index = (int) r.varint();
else if (f == 3 && w == 0) role = (int) r.varint();
else if (f == 2 && w == 2) {
Reader s = new Reader(r.bytes());
while (s.has()) { long t2 = s.varint(); int f2 = (int) (t2 >> 3); int w2 = (int) (t2 & 7);
if (f2 == 3 && w2 == 2) name = new String(s.bytes(), StandardCharsets.UTF_8); else s.skip(w2);}
} else r.skip(w);
}
if (index >= 0) {
String roleName = role == 1? "プライマリ": role == 2? "セカンダリ": "無効";
channels.put(index, (name.isEmpty()? "(名前なし)": name) + "（" + roleName + "）");
StringBuilder sb = new StringBuilder("チャネル一覧：\n");
for (Map.Entry<Integer, String> e: channels.entrySet()) {
sb.append(" ").append(e.getKey()).append(": ").append(e.getValue()).append("\n");
}
ui(() -> channelListView.setText(sb.toString().trim()));
appendRaw("[channel] " + index + ": " + name + " role=" + role);
}
}

void handlePacket(byte[] v) {
long from = 0; int channel = 0; byte[] decoded = null;
Reader r = new Reader(v);
while (r.has()) { long tag = r.varint(); int f = (int) (tag >> 3); int w = (int) (tag & 7);
if (f == 1 && w == 0) from = r.varint();
else if (f == 3 && w == 0) channel = (int) r.varint();
else if (f == 4 && w == 2) decoded = r.bytes();
else r.skip(w);
}
if (decoded == null) return;
long portnum = 0; byte[] payload = null;
Reader d = new Reader(decoded);
while (d.has()) { long tag = d.varint(); int f = (int) (tag >> 3); int w = (int) (tag & 7);
if (f == 1 && w == 0) portnum = d.varint();
else if (f == 2 && w == 2) payload = d.bytes();
else d.skip(w);
}
if (portnum!= 1 || payload == null) return; // TEXT_MESSAGE_APP のみ
String text = new String(payload, StandardCharsets.UTF_8);
appendRaw("[ch" + channel + "!" + Long.toHexString(from) + "] " + text);

boolean debug = debugCheck.isChecked();
if (text.contains("L1SSTAT")) {
updateSatelliteView(text);
return;
}
// 非Debug時は同一ペイロードの再送表示を省略する
if (!debug &&!seenPayloads.add(text)) return;
String decodedText = null;
try { decodedText = L1sDecoder.INSTANCE.decodeMessage(text);} catch (Exception ignored) {}
if (decodedText!= null) {
appendLog(decodedText + "\n（チャネル" + channel + "）");
} else if (text.contains("[QZSS]")) {
appendLog(text);
}
}

/** L1SSTATを衛星情報として表示する。 */
void updateSatelliteView(String text) {
int i = text.indexOf("L1SSTAT ");
if (i < 0) return;
Map<String, String> kv = new HashMap<>();
for (String part: text.substring(i + 8).trim().split(" ")) {
String[] p = part.split("=", 2);
if (p.length == 2) kv.put(p[0], p[1]);
}
String yn = "1".equals(kv.get("run"))? "受信中": "待機中";
String cont = "1".equals(kv.get("cont"))? "常時受信": "間欠受信";
String usb = "1".equals(kv.get("usb"))? "USB給電中": "バッテリー駆動";
String ago = kv.getOrDefault("ago", "0");
String last = "0".equals(ago)? "未受信": ago + "秒前";
StringBuilder sb = new StringBuilder();
if (activeReceiving) {
long remain = Math.max(0, (activeUntilMs - System.currentTimeMillis()) / 1000);
sb.append("残り約").append(remain).append("秒\n");
}
sb.append("状態：").append(yn).append(" / ").append(cont).append(" / ").append(usb).append("\n");
sb.append("衛星PRN：").append(kv.getOrDefault("prn", "-"))
.append("　MT43受信数：").append(kv.getOrDefault("mt43", "-"))
.append("　MT44受信数：").append(kv.getOrDefault("mt44", "-")).append("\n");
sb.append("最終受信：").append(last)
.append("　バッテリー：").append(kv.getOrDefault("batt", "-")).append("%\n");
if (kv.containsKey("ch")) {
sb.append("投稿先チャネル：").append(kv.get("ch"))
.append("　受信時間：").append(kv.getOrDefault("min", "-")).append("分")
.append("　GPS更新間隔：").append(kv.getOrDefault("per", "-")).append("秒\n");
}
if (kv.containsKey("dc")) {
sb.append("直近カテゴリDC：").append(kv.get("dc"))
.append("　報告分類RC：").append(kv.getOrDefault("rc", "-"))
.append("　棄却数：").append(kv.getOrDefault("rej", "-")).append("\n");
}
sb.append("（").append(now()).append(" 時点）");
ui(() -> satelliteView.setText(sb.toString()));
}

String parseLogRecord(byte[] v) {
Reader r = new Reader(v);
String msg = null;
while (r.has()) { long tag = r.varint(); int f = (int) (tag >> 3); int w = (int) (tag & 7);
if (w == 2) { byte[] p = r.bytes(); if (f == 3) msg = new String(p, StandardCharsets.UTF_8);}
else r.skip(w);
}
return msg!= null? msg: new String(v, StandardCharsets.UTF_8);
}

// ================= 設定送信 =================
void sendAdmin(byte[] adminMessage) {
byte[] data = concat(varintField(1, 6), bytesField(2, adminMessage)); // ADMIN_APP=6
byte[] packet = concat(varintField(2, myNode), bytesField(4, data));
writeToRadio(bytesField(1, packet)); // ToRadio.packet
}

/** 受信済みPositionConfig rawからfield5,6だけ差し替える（他項目を壊さない）。 */
byte[] rebuildPosition(long attempt, long interval) {
ByteArrayOutputStream o = new ByteArrayOutputStream();
if (positionConfigRaw!= null) {
Reader r = new Reader(positionConfigRaw);
while (r.has()) {
int start = r.pos;
long tag = r.varint(); int f = (int) (tag >> 3); int w = (int) (tag & 7);
r.skip(w);
if (f!= 5 && f!= 6) o.write(positionConfigRaw, start, r.pos - start);
}
}
return concat(o.toByteArray(), varintField(5, interval), varintField(6, attempt));
}

long buildAttempt(boolean activeTrigger) {
long minutes = parseLong(minutesIn, 5);
long channel = parseLong(channelIn, 1);
if (!enableCheck.isChecked() &&!activeTrigger) return 0;
long a = (MAGIC << 16) | ((channel & 0xf) << 9) | (minutes & 0xff);
if (usbCheck.isChecked()) a |= BIT_USB_CONT;
if (debugCheck.isChecked()) a |= BIT_DEBUG;
if (activeTrigger) a |= BIT_ACTIVE_TRIGGER;
return a;
}

void saveL1s(boolean activeTrigger) {
if (!connected) { toast("先にノードへ接続してください"); return;}
long interval = parseLong(intervalIn, 300);
long attempt = buildAttempt(activeTrigger);
byte[] config = bytesField(2, rebuildPosition(attempt, interval)); // Config.position
sendAdmin(bytesField(34, config)); // AdminMessage.set_config
appendRaw("[admin] L1S設定を送信 attempt=0x" + Long.toHexString(attempt) + " interval=" + interval + "s");
toast(activeTrigger? "能動的受信を開始しました（1分枠）": "L1S設定を送信しました");
}

/** 能動的受信：bit14を立てて送信し、1分枠の受信状態を表示する。 */
void startActiveReception() {
if (!connected) { toast("先にノードへ接続してください"); return;}
if (!enableCheck.isChecked()) enableCheck.setChecked(true);
saveL1s(true);
activeReceiving = true;
activeUntilMs = System.currentTimeMillis() + 60_000;
ui(() -> {
activeButton.setEnabled(false);
satelliteView.setText("1分枠で受信しています…\n"
+ "衛星PRN・MT43/MT44受信数はL1SSTAT受信時に更新されます。");
});
handler.postDelayed(() -> {
activeReceiving = false;
ui(() -> activeButton.setEnabled(true));
appendLog("能動的受信（1分枠）が終了しました。");
}, 60_000);
}

void createChannel() {
if (!connected) { toast("先にノードへ接続してください"); return;}
String name = channelNameIn.getText().toString().trim();
if (name.isEmpty()) { toast("チャネル名を入力してください"); return;}
int index = 1;
while (index <= 7 && channels.containsKey(index)
&&!channels.get(index).contains("無効")) index++;
if (index > 7) { toast("空きチャネルがありません"); return;}
byte[] settings = concat(bytesField(2, new byte[]{1}), // psk = デフォルト
bytesField(3, name.getBytes(StandardCharsets.UTF_8)));
byte[] channel = concat(varintField(1, index), bytesField(2, settings),
varintField(3, 2)); // role = SECONDARY
sendAdmin(bytesField(33, channel)); // AdminMessage.set_channel
channelIn.setText(String.valueOf(index));
appendRaw("[admin] チャネル" + index + "「" + name + "」を作成");
toast("チャネル" + index + "を作成しました。続けて「L1S設定をノードへ保存する」を押してください");
}

long parseLong(EditText e, long fallback) {
try { return Long.parseLong(e.getText().toString().trim());}
catch (Exception ex) { return fallback;}
}

// ================= Rawログ保存・共有 =================
void saveRawLog() {
try {
File dir = new File(getFilesDir(), "logs");
if (!dir.exists()) dir.mkdirs();
File f = new File(dir, "l1s-raw-" + fileFmt.format(new Date()) + ".log");
try (FileWriter w = new FileWriter(f)) { w.write(rawBuffer.toString());}
toast("保存しました: " + f.getAbsolutePath());
appendRaw("[app] Rawログを保存: " + f.getName());
} catch (Exception e) {
toast("保存失敗: " + e.getMessage());
}
}
void shareRawLog() {
Intent intent = new Intent(Intent.ACTION_SEND);
intent.setType("text/plain");
intent.putExtra(Intent.EXTRA_SUBJECT, "T1000-E L1S Rawログ");
intent.putExtra(Intent.EXTRA_TEXT, rawBuffer.toString());
startActivity(Intent.createChooser(intent, "Rawログを共有"));
}
}
