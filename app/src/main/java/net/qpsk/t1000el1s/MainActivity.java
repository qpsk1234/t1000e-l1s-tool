package net.qpsk.t1000el1s;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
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
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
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
* bit0-6 1回の受信時間（分、1〜120）
* bit8 USB給電中は常時受信
* bit9-11 投稿先チャネル番号（0〜7）
* bit13 Debug有効（Raw表示・重複排除無効化をファームへ通知）
* bit14 能動的受信トリガ（即時受信開始）
* bit7+bit12 能動的受信の時間コード（bit7=下位、bit12=上位：
*   0=1分、1=3分、2=5分、3=10分。トリガ送信時のみ立て、
*   ファームが消費して消す。旧ファーム／旧アプリでは常に1分枠）
* bit15 重複排除キャッシュのリセットトリガ（同上、消費後に消える）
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
static final int BIT_DUR_LO = 1 << 7;
static final int BIT_DUR_HI = 1 << 12;
static final int BIT_DEDUP_RESET = 1 << 15;
static final int[] ACTIVE_MINUTES = {1, 3, 5, 10};

// ---- UI ----
TextView statusView; // 接続状態
TextView channelListView; // チャネル一覧
TextView satelliteView; // 受信状態・衛星情報
TextView logView; // 受信ログ（デコード済み）
TextView rawView; // Rawパケット（Debug時のみ表示）
LinearLayout rawSection;
Switch enableCheck; // L1S受信 有効/無効
Switch usbCheck; // USB給電中は常時受信
Switch debugCheck; // Debug有効
EditText minutesIn; // L1S監視間隔: 1回の受信時間（分）
EditText intervalIn; // GPS監視間隔（秒）
EditText channelIn; // 投稿先チャネル番号
EditText channelNameIn; // 新規チャネル名
Button activeButton; // 能動的受信
RadioGroup activeDurGroup; // 能動的受信の時間選択
TextView activeRemainView;
ProgressBar activeProgress;
boolean darkMode;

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

// ================= UI構築（タイル／カードレイアウト） =================
int cBg, cCard, cText, cSub, cAccent, cBorder, cChip;
void initColors() {
darkMode = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
== Configuration.UI_MODE_NIGHT_YES;
if (darkMode) {
cBg = Color.rgb(0x10,0x14,0x18); cCard = Color.rgb(0x1a,0x21,0x29);
cText = Color.rgb(0xe8,0xec,0xf1); cSub = Color.rgb(0x9a,0xa7,0xb5);
cAccent = Color.rgb(0x4c,0xc3,0x8a); cBorder = Color.rgb(0x2c,0x36,0x42);
cChip = Color.rgb(0x24,0x33,0x2b);
} else {
cBg = Color.rgb(0xf2,0xf4,0xf7); cCard = Color.WHITE;
cText = Color.rgb(0x17,0x1d,0x24); cSub = Color.rgb(0x5c,0x6a,0x78);
cAccent = Color.rgb(0x0e,0x7a,0x45); cBorder = Color.rgb(0xdd,0xe3,0xea);
cChip = Color.rgb(0xe3,0xf2,0xe9);
}
}
GradientDrawable rounded(int fill, int stroke, float radius) {
GradientDrawable g = new GradientDrawable();
g.setColor(fill); g.setCornerRadius(dp((int) radius));
if (stroke != 0) g.setStroke(dp(1), stroke);
return g;
}
/** タイル（カード）を1枚作って返す。中身は返り値のLinearLayoutへ追加する。 */
LinearLayout tile(LinearLayout root, String icon, String title, String subtitle) {
LinearLayout card = new LinearLayout(this);
card.setOrientation(LinearLayout.VERTICAL);
card.setBackground(rounded(cCard, cBorder, 18));
card.setElevation(dp(2));
int pad = dp(18);
card.setPadding(pad, pad, pad, pad);
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
lp.setMargins(dp(14), dp(7), dp(14), dp(7));
card.setLayoutParams(lp);
TextView t = new TextView(this);
t.setText(icon + "  " + title);
t.setTextSize(17); t.setTypeface(Typeface.DEFAULT_BOLD); t.setTextColor(cText);
card.addView(t);
if (subtitle != null) {
TextView st = new TextView(this);
st.setText(subtitle); st.setTextSize(12.5f); st.setTextColor(cSub);
st.setPadding(0, dp(3), 0, dp(8));
card.addView(st);
}
root.addView(card);
return card;
}
void buildUi() {
initColors();
ScrollView scroll = new ScrollView(this);
scroll.setBackgroundColor(cBg);
scroll.setFillViewport(true);
LinearLayout root = new LinearLayout(this);
root.setOrientation(LinearLayout.VERTICAL);
root.setPadding(0, dp(8), 0, dp(24));
scroll.addView(root);

// ヘッダー
LinearLayout header = new LinearLayout(this);
header.setOrientation(LinearLayout.VERTICAL);
header.setPadding(dp(22), dp(14), dp(22), dp(6));
TextView appTitle = new TextView(this);
appTitle.setText("T1000-E L1S設定");
appTitle.setTextSize(26); appTitle.setTypeface(Typeface.DEFAULT_BOLD); appTitle.setTextColor(cText);
header.addView(appTitle);
TextView appSub = new TextView(this);
appSub.setText("みちびきL1S災危通報の設定と受信確認");
appSub.setTextSize(13); appSub.setTextColor(cSub);
header.addView(appSub);
root.addView(header);

// --- 接続タイル ---
LinearLayout conn = tile(root, "◉", "接続", "T1000-E（Meshtasticノード）へBLE接続します");
statusView = chip(conn, "未接続");
note(conn, "BLE接続は1アプリずつです。公式アプリが接続中の場合、本アプリからは接続できません。");
Button scan = primaryButton(conn, "ノードをスキャン");
scan.setOnClickListener(v -> startScan());
deviceList = new LinearLayout(this);
deviceList.setOrientation(LinearLayout.VERTICAL);
conn.addView(deviceList);
Button reconnect = secondaryButton(conn, "前回のノードへ再接続");
reconnect.setOnClickListener(v -> reconnectLast());
Button disconnect = secondaryButton(conn, "BLE接続を切断する");
note(conn, "スマホ側に接続中状態が残ってスキャンに出ない場合は、再接続ボタンでアドレス指定接続を試すか、切断で接続状態を解放してください。予期せぬ切断時は自動再接続します。");
disconnect.setOnClickListener(v -> disconnect());

// --- L1S受信設定タイル ---
LinearLayout recv = tile(root, "◎", "L1S受信設定", "みちびき災危通報（MT43 / MT44）の受信");
enableCheck = switchRow(recv, "災危通報を受信する",
"QZSS追尾とL1S受信を開始し、投稿先チャネルへ投稿します");
usbCheck = switchRow(recv, "USB給電中は常時受信",
"給電中は連続受信、バッテリー駆動時は間欠受信になります");

// --- 監視間隔タイル ---
LinearLayout interval = tile(root, "◔", "監視間隔", "受信時間とGPS起動周期のバランス");
label(interval, "L1S監視間隔：1回の受信時間（分）");
minutesIn = input(interval, "例：5");
note(interval, "長くするほど取りこぼしにくくなりますが、消費電力が増えます。");
label(interval, "GPS監視間隔：GPS更新間隔（秒）");
intervalIn = input(interval, "例：300");
note(interval, "常時受信の条件：「USB給電中」または「受信時間（分×60秒）≧ GPS更新間隔」。例）5分／300秒＝常時、1分／600秒＝10分に1分だけ受信。");

// --- 投稿先チャネルタイル ---
LinearLayout ch = tile(root, "#", "投稿先チャネル", "災危通報を投稿するセカンダリチャネル");
label(ch, "投稿先チャネル番号（1〜7）");
channelIn = input(ch, "例：1");
note(ch, "通常の会話チャネルを汚さないよう、L1S専用チャネルがおすすめです。");
channelListView = text(ch, "チャネル一覧：（接続後に表示されます）");
label(ch, "新規セカンダリチャネル名");
channelNameIn = input(ch, "例：QZSS-L1S");
channelNameIn.setInputType(InputType.TYPE_CLASS_TEXT);
Button addCh = secondaryButton(ch, "チャネルを作成して投稿先にする");
addCh.setOnClickListener(v -> createChannel());
Button save = primaryButton(ch, "L1S設定をノードへ保存");
save.setOnClickListener(v -> saveL1s(false));

// --- 能動的受信タイル ---
LinearLayout active = tile(root, "▶", "能動的受信", "今すぐ指定時間だけ受信して状態を確認");
label(active, "受信時間");
activeDurGroup = new RadioGroup(this);
activeDurGroup.setOrientation(LinearLayout.HORIZONTAL);
for (int i = 0; i < ACTIVE_MINUTES.length; i++) {
RadioButton rb = new RadioButton(this);
rb.setText(ACTIVE_MINUTES[i] + "分");
rb.setTextColor(cText); rb.setTextSize(15);
rb.setId(i);
activeDurGroup.addView(rb, new LinearLayout.LayoutParams(0, -2, 1));
}
activeDurGroup.check(0);
active.addView(activeDurGroup);
activeButton = primaryButton(active, "能動的受信を開始");
activeRemainView = text(active, "");
activeProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
activeProgress.setMax(60); activeProgress.setProgress(0);
activeProgress.setVisibility(View.GONE);
active.addView(activeProgress);
note(active, "設定周期にかかわらず即時受信します。空が見える場所で試してください。診断（L1SSTAT）は1分枠では終了時に1回、それより長い枠では毎分、アプリにだけ届きます（チャネル投稿はしません）。");
activeButton.setOnClickListener(v -> startActiveReception());
Button dedupReset = secondaryButton(active, "重複排除キャッシュをリセット");
note(active, "ノード側で覚えている受信済み災危通報（最大64件）を消し、同じ内容でも再び投稿されるようにします。");
dedupReset.setOnClickListener(v -> confirmDedupReset());

// --- 衛星情報タイル ---
LinearLayout sat = tile(root, "✦", "受信状態・衛星情報", "L1SSTAT（デバッグログ経由、約1分ごと）");
satelliteView = text(sat, "まだ受信状態を取得していません。接続後のL1SSTATか、能動的受信で確認できます。");
satelliteView.setLineSpacing(dp(2), 1.15f);

// --- 受信ログタイル ---
LinearLayout logTile = tile(root, "☰", "受信ログ", "デコード済み災危通報（アプリ内に保持されます）");
note(logTile, "Debug無効時は同じ内容の繰り返し表示を省略します。");
logView = text(logTile, "");
logView.setTextIsSelectable(true);
logView.setLineSpacing(dp(2), 1.15f);
LinearLayout logBtns = buttonRow(logTile);
Button shareLog = rowButton(logBtns, "共有");
shareLog.setOnClickListener(v -> shareText("受信ログ", logBuffer.toString()));
Button clearLog = rowButton(logBtns, "消去");
clearLog.setOnClickListener(v -> {
logBuffer.setLength(0); seenPayloads.clear();
LogStore.clear(this, LogStore.RECEPTION);
ui(() -> logView.setText(""));
toast("受信ログを消去しました");
});

// --- デバッグタイル ---
LinearLayout dbg = tile(root, "⚙", "デバッグ", "Rawパケットとノードのデバッグログ（アプリ内に保持）");
debugCheck = switchRow(dbg, "Debugを有効にする",
"Raw表示・記録と、ファーム側の重複排除無効化（要・設定保存）");
rawSection = new LinearLayout(this);
rawSection.setOrientation(LinearLayout.VERTICAL);
rawSection.setVisibility(View.GONE);
dbg.addView(rawSection);
rawView = text(rawSection, "");
rawView.setTextIsSelectable(true);
rawView.setTypeface(Typeface.MONOSPACE);
rawView.setTextSize(11);
LinearLayout rawBtns = buttonRow(dbg);
Button saveRaw = rowButton(rawBtns, "保存");
saveRaw.setOnClickListener(v -> saveRawLog());
Button shareRaw = rowButton(rawBtns, "共有");
shareRaw.setOnClickListener(v -> shareRawLog());
Button clearRaw = rowButton(rawBtns, "消去");
clearRaw.setOnClickListener(v -> {
rawBuffer.setLength(0);
LogStore.clear(this, LogStore.DEBUG);
ui(() -> rawView.setText(""));
toast("Debugログを消去しました");
});
debugCheck.setOnCheckedChangeListener((v, on) ->
rawSection.setVisibility(on ? View.VISIBLE : View.GONE));

TextView footer = new TextView(this);
footer.setText("T1000-E L1S設定 v2.4　通常のMeshtastic利用は公式アプリで");
footer.setTextSize(11); footer.setTextColor(cSub);
footer.setGravity(android.view.Gravity.CENTER);
footer.setPadding(0, dp(14), 0, 0);
root.addView(footer);

setContentView(scroll);
loadStoredLogs();
}

int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
TextView chip(LinearLayout r, String s) {
TextView t = new TextView(this);
t.setText(s); t.setTextSize(14); t.setTypeface(Typeface.DEFAULT_BOLD);
t.setTextColor(cAccent);
t.setBackground(rounded(cChip, 0, 20));
t.setPadding(dp(14), dp(7), dp(14), dp(7));
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
lp.bottomMargin = dp(8);
t.setLayoutParams(lp);
r.addView(t); return t;
}
void label(LinearLayout r, String s) {
TextView t = text(r, s); t.setTypeface(Typeface.DEFAULT_BOLD); t.setTextSize(14);
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
lp.topMargin = dp(12); lp.bottomMargin = dp(4);
t.setLayoutParams(lp);
}
void note(LinearLayout r, String s) {
TextView t = text(r, s); t.setTextSize(12); t.setTextColor(cSub);
t.setLineSpacing(dp(1), 1.15f);
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
lp.topMargin = dp(4); lp.bottomMargin = dp(6);
t.setLayoutParams(lp);
}
TextView text(LinearLayout r, String s) {
TextView t = new TextView(this); t.setText(s);
t.setTextSize(14.5f); t.setTextColor(cText);
r.addView(t); return t;
}
Button primaryButton(LinearLayout r, String s) {
Button b = new Button(this); b.setText(s);
b.setTextColor(Color.WHITE); b.setTextSize(15); b.setTypeface(Typeface.DEFAULT_BOLD);
b.setBackground(rounded(cAccent, 0, 14));
b.setAllCaps(false);
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
lp.topMargin = dp(10); lp.bottomMargin = dp(4);
b.setLayoutParams(lp);
r.addView(b); return b;
}
Button secondaryButton(LinearLayout r, String s) {
Button b = new Button(this); b.setText(s);
b.setTextColor(cAccent); b.setTextSize(14.5f);
b.setBackground(rounded(cCard, cAccent, 14));
b.setAllCaps(false);
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(48));
lp.topMargin = dp(8); lp.bottomMargin = dp(2);
b.setLayoutParams(lp);
r.addView(b); return b;
}
LinearLayout buttonRow(LinearLayout r) {
LinearLayout row = new LinearLayout(this);
row.setOrientation(LinearLayout.HORIZONTAL);
r.addView(row); return row;
}
Button rowButton(LinearLayout row, String s) {
Button b = new Button(this); b.setText(s);
b.setTextColor(cAccent); b.setTextSize(14);
b.setBackground(rounded(cCard, cBorder, 12));
b.setAllCaps(false);
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
lp.setMargins(dp(3), dp(8), dp(3), dp(2));
b.setLayoutParams(lp);
row.addView(b); return b;
}
Switch switchRow(LinearLayout r, String title, String desc) {
LinearLayout row = new LinearLayout(this);
row.setOrientation(LinearLayout.HORIZONTAL);
row.setGravity(android.view.Gravity.CENTER_VERTICAL);
LinearLayout texts = new LinearLayout(this);
texts.setOrientation(LinearLayout.VERTICAL);
TextView t = new TextView(this);
t.setText(title); t.setTextSize(15); t.setTypeface(Typeface.DEFAULT_BOLD); t.setTextColor(cText);
texts.addView(t);
TextView d = new TextView(this);
d.setText(desc); d.setTextSize(12); d.setTextColor(cSub);
texts.addView(d);
row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
Switch sw = new Switch(this);
row.addView(sw);
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
lp.topMargin = dp(8); lp.bottomMargin = dp(8);
row.setLayoutParams(lp);
r.addView(row);
return sw;
}
EditText input(LinearLayout r, String hint) {
EditText t = new EditText(this); t.setHint(hint);
t.setInputType(InputType.TYPE_CLASS_NUMBER);
t.setTextSize(16); t.setTextColor(cText); t.setHintTextColor(cSub);
t.setBackground(rounded(darkMode ? Color.rgb(0x12,0x17,0x1e) : Color.rgb(0xf7,0xf9,0xfb), cBorder, 12));
t.setPadding(dp(14), dp(10), dp(14), dp(10));
r.addView(t); return t;
}
void ui(Runnable r) { handler.post(r);}
void setStatus(String s) { ui(() -> statusView.setText(s));}
void toast(String s) { ui(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show());}
String now() { return timeFmt.format(new Date());}

/** 受信ログ（デコード済み）へ追記。新しいものを上に表示。 */
void appendLog(String s) {
String line = "[" + stamp() + "] " + s;
logBuffer.insert(0, line + "\n\n");
LogStore.append(this, LogStore.RECEPTION, line);
ui(() -> logView.setText(logBuffer.toString()));
}
String stamp() {
return new SimpleDateFormat("MM/dd HH:mm:ss", Locale.JAPAN).format(new Date());
}
/** アプリ内に保持したログを起動時に読み戻す。 */
void loadStoredLogs() {
String rec = LogStore.readNewestFirst(this, LogStore.RECEPTION);
if (!rec.isEmpty()) { logBuffer.append(rec); logView.setText(rec); }
String dbg = LogStore.read(this, LogStore.DEBUG);
if (!dbg.isEmpty()) { rawBuffer.append(dbg); rawView.setText(dbg); }
}
void shareText(String subject, String body) {
Intent intent = new Intent(Intent.ACTION_SEND);
intent.setType("text/plain");
intent.putExtra(Intent.EXTRA_SUBJECT, "T1000-E L1S " + subject);
intent.putExtra(Intent.EXTRA_TEXT, body);
startActivity(Intent.createChooser(intent, subject + "を共有"));
}
/** Rawログへ追記・記録（Debug時のみ表示）。 */
void appendRaw(String s) {
String line = "[" + stamp() + "] " + s;
rawBuffer.append(line).append("\n");
LogStore.append(this, LogStore.DEBUG, line);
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
if (FROM_NUM.equals(c.getUuid())) { appendRaw("[rx] FromNum通知"); drainFromRadio(); }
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
appendRaw("[tx] ToRadio.want_config_id=12345");
writeToRadio(varintField(3, 12345)); // ToRadio.want_config_id
for (int i = 1; i <= 60; i++) handler.postDelayed(MainActivity.this::drainFromRadio, i * 500L);
// 設定ダンプ後も2秒ごとにFromRadioを読み続ける。FromNum通知だけに
// 頼ると、通知取りこぼしでL1SSTAT等の診断が表示されなかった。
Runnable[] poller = new Runnable[1];
poller[0] = () -> { if (connected) { drainFromRadio();
handler.postDelayed(poller[0], 2000); } };
handler.postDelayed(poller[0], 31000);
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
// GATT操作は同時1つまで。busy中は保留し、完了コールバックで再開する。
// 以前はbusy中のreadが黙って失敗し、FromNum通知を取りこぼすと
// 設定ダンプ後のパケット（L1SSTAT診断等）が一切表示されなかった。
if (gattBusy) { drainPending = true; return; }
gattBusy = true;
boolean ok = false;
try { ok = gatt.readCharacteristic(fromRadio); } catch (Exception ignored) {}
if (!ok) { gattBusy = false; drainPending = true;
handler.postDelayed(this::drainFromRadio, 300); }
}
void onFromRadioValue(byte[] v) {
if (v == null || v.length == 0) return;
handleFromRadio(v);
handler.postDelayed(this::drainFromRadio, 30);
}
void writeToRadio(byte[] v) {
if (gatt == null || toRadio == null) { toast("ノードに接続されていません");
appendRaw("[tx] ToRadio書き込み失敗: 未接続 len=" + v.length); return;}
if (gattBusy) { handler.postDelayed(() -> writeToRadio(v), 200); return; }
toRadio.setValue(v);
toRadio.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
gattBusy = true;
boolean ok = gatt.writeCharacteristic(toRadio);
appendRaw("[tx] ToRadio len=" + v.length + " writeCharacteristic=" + ok);
if (!ok) {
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
// MeshPacket.from/to/id are fixed32 (wire type 5), not varint. Encoding "to"
// as varint made nanopb drop it, so admin packets arrived with to=0 and
// were never delivered locally to AdminModule on the develop firmware.
static byte[] fixed32Field(int field, long v) {
return concat(varint((field << 3) | 5),
new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)});
}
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
case 2: appendRaw("[rx] FromRadio packet len=" + payload.length);
handlePacket(payload); break; // packet
case 3: appendRaw("[rx] FromRadio my_info len=" + payload.length);
handleMyInfo(payload); break; // my_info
case 5: appendRaw("[rx] FromRadio config len=" + payload.length);
handleConfig(payload); break; // config
case 10: appendRaw("[rx] FromRadio channel len=" + payload.length);
handleChannel(payload); break; // channel
default: appendRaw("[rx] FromRadio field=" + field + " len=" + payload.length);
break;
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
minutesIn.setText(String.valueOf(a & 0x7f));
intervalIn.setText(String.valueOf(iv));
channelIn.setText(String.valueOf((a >> 9) & 0x7));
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
if (f == 1 && w == 5) { from = (r.b[r.pos] & 0xffL) | ((r.b[r.pos + 1] & 0xffL) << 8)
| ((r.b[r.pos + 2] & 0xffL) << 16) | ((r.b[r.pos + 3] & 0xffL) << 24); r.pos += 4; }
else if (f == 1 && w == 0) from = r.varint();
else if (f == 3 && w == 0) channel = (int) r.varint();
else if (f == 4 && w == 2) decoded = r.bytes();
else r.skip(w);
}
if (decoded == null) { appendRaw("[rx] packet from=!" + Long.toHexString(from)
+ " ch=" + channel + " decodedなし（暗号化等）"); return; }
long portnum = 0; byte[] payload = null;
Reader d = new Reader(decoded);
while (d.has()) { long tag = d.varint(); int f = (int) (tag >> 3); int w = (int) (tag & 7);
if (f == 1 && w == 0) portnum = d.varint();
else if (f == 2 && w == 2) payload = d.bytes();
else d.skip(w);
}
if (portnum!= 1 || payload == null) {
appendRaw("[rx] packet from=!" + Long.toHexString(from) + " ch=" + channel
+ " portnum=" + portnum + " len=" + (payload == null ? 0 : payload.length));
return; } // TEXT_MESSAGE_APP のみ表示
String text = new String(payload, StandardCharsets.UTF_8);
appendRaw("[ch" + channel + "!" + Long.toHexString(from) + "] " + text);

boolean debug = debugCheck.isChecked();
if (text.contains("L1SSTAT")) {
updateSatelliteView(text);
appendLog(text); // 受信ログにも残す（衛星情報欄だけだと見落とす）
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
if (kv.containsKey("remain") && !"0".equals(kv.get("remain")))
sb.append("能動的受信の残り：約").append(kv.get("remain")).append("秒\n");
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
// 送信AdminMessageの種類をログに残す（先頭フィールド番号で判定）
try { Reader ar = new Reader(adminMessage); long atag = ar.varint();
int afield = (int) (atag >> 3);
String kind = afield == 34 ? "set_config" : afield == 33 ? "set_channel"
: "field" + afield;
appendRaw("[tx] AdminMessage " + kind + " len=" + adminMessage.length
+ " to=!" + Long.toHexString(myNode));
} catch (Exception ignored) {}
byte[] data = concat(varintField(1, 6), bytesField(2, adminMessage)); // ADMIN_APP=6
// MeshPacket.to/id are fixed32. Give every admin packet a fresh id like
// official clients do (id=0 packets get no queue-status tracking).
byte[] packet = concat(fixed32Field(2, myNode), bytesField(4, data),
fixed32Field(6, (System.nanoTime() & 0x7fffffffL) | 1));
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
long a = (MAGIC << 16) | ((channel & 0x7) << 9) | (minutes & 0x7f);
if (usbCheck.isChecked()) a |= BIT_USB_CONT;
if (debugCheck.isChecked()) a |= BIT_DEBUG;
if (activeTrigger) {
a |= BIT_ACTIVE_TRIGGER;
int code = activeDurationCode();
if ((code & 1) != 0) a |= BIT_DUR_LO;
if ((code & 2) != 0) a |= BIT_DUR_HI;
}
return a;
}

int activeDurationCode() {
int id = activeDurGroup != null ? activeDurGroup.getCheckedRadioButtonId() : 0;
return id >= 0 && id < ACTIVE_MINUTES.length ? id : 0;
}
int activeDurationMinutes() { return ACTIVE_MINUTES[activeDurationCode()]; }

void sendAttempt(long attempt, long interval, String toastMsg) {
byte[] config = bytesField(2, rebuildPosition(attempt, interval)); // Config.position
sendAdmin(bytesField(34, config)); // AdminMessage.set_config
appendRaw("[admin] L1S設定を送信 attempt=0x" + Long.toHexString(attempt) + " interval=" + interval + "s"
+ " ch=" + ((attempt >> 9) & 0x7) + " min=" + (attempt & 0x7f)
+ " usb=" + ((attempt & BIT_USB_CONT) != 0) + " dbg=" + ((attempt & BIT_DEBUG) != 0)
+ " act=" + ((attempt & BIT_ACTIVE_TRIGGER) != 0)
+ ((attempt & BIT_ACTIVE_TRIGGER) != 0 ? " dur=" + activeDurationMinutes() + "min" : "")
+ ((attempt & BIT_DEDUP_RESET) != 0 ? " dedupReset=true" : ""));
toast(toastMsg);
}

void saveL1s(boolean activeTrigger) {
if (!connected) { toast("先にノードへ接続してください"); return;}
long interval = parseLong(intervalIn, 300);
sendAttempt(buildAttempt(activeTrigger), interval,
activeTrigger ? "能動的受信を開始しました（" + activeDurationMinutes() + "分枠）" : "L1S設定を送信しました");
}

/** 重複排除キャッシュのリセット：誤操作防止に確認してからbit15を送る。 */
void confirmDedupReset() {
if (!connected) { toast("先にノードへ接続してください"); return;}
new AlertDialog.Builder(this)
.setTitle("重複排除キャッシュをリセット")
.setMessage("ノード側で覚えている受信済み災危通報（最大64件）を消します。同じ内容の警報でも再び投稿されるようになります。よろしいですか？")
.setPositiveButton("リセットする", (d, w) -> {
long attempt = (buildAttempt(true)
& ~(long) (BIT_ACTIVE_TRIGGER | BIT_DUR_LO | BIT_DUR_HI)) | BIT_DEDUP_RESET;
sendAttempt(attempt, parseLong(intervalIn, 300), "重複排除キャッシュのリセットを送信しました");
})
.setNegativeButton("キャンセル", null)
.show();
}

/** 能動的受信：bit14と時間コードを立てて送信し、枠の受信状態を表示する。 */
void startActiveReception() {
if (!connected) { toast("先にノードへ接続してください"); return;}
if (!enableCheck.isChecked()) enableCheck.setChecked(true);
final int durMin = activeDurationMinutes();
final int durSec = durMin * 60;
saveL1s(true);
activeReceiving = true;
activeUntilMs = System.currentTimeMillis() + durSec * 1000L;
ui(() -> {
activeButton.setEnabled(false);
satelliteView.setText(durMin + "分枠で受信しています…\n"
+ "衛星PRN・MT43/MT44受信数はL1SSTAT受信時（"
+ (durMin <= 1 ? "終了時" : "毎分") + "）に更新されます。");
});
ui(() -> {
activeProgress.setMax(durSec);
activeProgress.setVisibility(View.VISIBLE);
activeProgress.setProgress(durSec);
activeRemainView.setText("受信中… 残り約" + durSec + "秒");
});
Runnable[] ticker = new Runnable[1];
ticker[0] = () -> {
long remain = Math.max(0, (activeUntilMs - System.currentTimeMillis()) / 1000);
ui(() -> {
activeProgress.setProgress((int) remain);
activeRemainView.setText(remain > 0 ? "受信中… 残り約" + remain + "秒" : "");
});
if (remain > 0 && activeReceiving) handler.postDelayed(ticker[0], 1000);
};
handler.postDelayed(ticker[0], 1000);
handler.postDelayed(() -> {
activeReceiving = false;
ui(() -> {
activeButton.setEnabled(true);
activeProgress.setVisibility(View.GONE);
activeRemainView.setText("");
});
appendLog("能動的受信（" + durMin + "分枠）が終了しました。");
}, durSec * 1000L);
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
