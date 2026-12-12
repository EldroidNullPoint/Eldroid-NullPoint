// =============================================================================
//  SmartDock_Firmware.ino
//  ESP32 firmware for the SmartDock IoT RFID Equipment Management Tower.
//
//  Implements the shared DATA_CONTRACT.md:
//    - canonical box ids box_01 .. box_0N
//    - real epoch-millisecond timestamps (NTP)
//    - RFID-first authorization with a 60-second session
//    - canonical transactions schema for every event
//    - atomic-ish sync of boxes/{id} and equipment/{id}
//
//  Hardware:
//    IR_PINS[4]   = { 34, 35, 36, 39 }  — active LOW = item present
//    LED_GREEN[4] = { 32, 25, 27, 13 }
//    LED_RED[4]   = { 33, 26, 14, 17 }
//    PIN_BUZZER   = 4 (5V active HIGH)
//    RFID: SS=5, RST=16, SPI SCK=18 MOSI=23 MISO=19
//
//  Firestore collections:
//    boxes/{box_0N}        device telemetry
//    equipment/{box_0N}    loan state
//    transactions/{id}     append-only event log
//    rfidCards/{uid}, users/{uid}, appConfig/borrowingPolicy  read-only
// =============================================================================

#include <Arduino.h>
#include <WiFi.h>
#include <SPI.h>
#include <MFRC522.h>
#include <time.h>
#include <Firebase_ESP_Client.h>
#include "addons/TokenHelper.h"
#include "addons/RTDBHelper.h"

// =============================================================================
//  ── USER CONFIG ──────────────────────────────────────────────────────────
// =============================================================================

#define WIFI_SSID             "YOUR_WIFI_SSID"
#define WIFI_PASSWORD         "YOUR_WIFI_PASSWORD"
#define FIREBASE_API_KEY      "AIzaSyD4tMBe5Y2UUlv5S_lp_wtAAIMocDkDCvw"
#define FIREBASE_PROJECT_ID   "eldroid-nullpoint"
#define FIREBASE_DEVICE_EMAIL    "smartdockadmin@gmail.com"
#define FIREBASE_DEVICE_PASSWORD "smartdockadmin123"

#define ACTIVE_BOXES          4
#define DEFAULT_LOAN_MS       (180UL * 60UL * 1000UL)   // fallback 3 hours
#define TZ_OFFSET_SEC         (8UL * 3600UL)            // Asia/Manila (UTC+8)

// =============================================================================
//  ── PIN DEFINITIONS ──────────────────────────────────────────────────────
// =============================================================================

#define PIN_RFID_SS   5
#define PIN_RFID_RST  16

const uint8_t IR_PINS[4]   = { 34, 35, 36, 39 };
const uint8_t LED_GREEN[4] = { 32, 25, 27, 13 };
const uint8_t LED_RED[4]   = { 33, 26, 14, 17 };

#define PIN_BUZZER  4

// =============================================================================
//  ── TIMING CONSTANTS ─────────────────────────────────────────────────────
// =============================================================================

#define IR_DEBOUNCE_MS     200
#define SESSION_WINDOW_MS  60000UL       // 60-second RFID session
#define HEARTBEAT_MS       30000UL

// =============================================================================
//  ── TYPES ────────────────────────────────────────────────────────────────
// =============================================================================

struct Box {
    uint8_t   index;
    bool      irStable;
    bool      irRaw;
    uint32_t  irChangeAt;
    bool      available;             // mirror of irStable
    String    currentBorrowerUid;
};

enum class BuzzPattern : uint8_t {
    NONE,
    OK_BEEP,        // 1 short  — valid tap / commit
    LONG_BEEP,      // 1 long   — unknown or disabled card
    DENY_2,         // 2 long   — ineligible borrower
    DENY_3,         // 3 short  — wrong box
    ALARM           // 10 short — unauthorized change
};

struct BuzzerState {
    BuzzPattern pattern = BuzzPattern::NONE;
    uint8_t     repsDone = 0;
    bool        buzzing = false;
    uint32_t    changedAt = 0;
};

struct Session {
    bool      active = false;
    int8_t    targetBox = -1;
    bool      isReturn = false;
    String    borrowerUid;
    String    borrowerName;
    String    sessionId;
    uint32_t  startedAt = 0;
    uint32_t  expiresAt = 0;
};

struct BorrowingPolicy {
    bool    loaded = false;
    bool    borrowingEnabled = true;
    uint32_t maxDurationMs = DEFAULT_LOAN_MS;
    uint16_t openMinutes = 0;
    uint16_t borrowCutoffMinutes = 24 * 60;
    uint8_t allowedDayMask = 0x7F;   // Mon..Sun
};

// =============================================================================
//  ── GLOBALS ──────────────────────────────────────────────────────────────
// =============================================================================

MFRC522     rfid(PIN_RFID_SS, PIN_RFID_RST);
FirebaseData   fbdo;
FirebaseAuth   fbAuth;
FirebaseConfig fbConfig;

Box            boxes[4];
BuzzerState    buzzer;
Session        session;
BorrowingPolicy policy;
bool           firebaseReady = false;
bool           timeReady = false;
uint32_t       lastHeartbeatAt = 0;

// =============================================================================
//  ── FORWARD DECLARATIONS ─────────────────────────────────────────────────
// =============================================================================

void setupPins();
void setupWiFi();
void setupTime();
void setupFirebase();
void loadPolicy();
void initBoxStates();
void loopRFID();
void loopBoxes();
void loopBuzzer();
void loopHeartbeat();

void handleRFIDTap(const String& uid);
void openSession(int8_t idx, bool isReturn, const String& uid, const String& name);
void closeSession(bool committed);
void onBorrow(uint8_t idx, const String& uid, const String& name);
void onReturn(uint8_t idx, const String& uid, const String& name);
void onUnauthorisedChange(uint8_t idx);
void setLED(uint8_t idx, bool itemPresent);

void startBuzz(BuzzPattern pattern);
String getBoxDocId(uint8_t idx);
uint64_t getEpochMs();
uint32_t getLocalMinutesNow();
uint8_t getLocalWeekdayNow();

bool firestoreGetDoc(const String& docPath, FirebaseJson& out);
bool firestoreQueryCollection(const String& collection, const String& field,
                              const String& value, FirebaseJson& out);
bool lookupCard(const String& uid, String& borrowerUid);
bool loadBorrower(const String& uid, String& fullName, bool& eligible,
                  String& denyReason, int& activeLoans, bool& overdue);
bool loadActiveLoanBox(const String& uid, String& equipmentId);
void writeBoxTelemetry(uint8_t idx);
bool updateEquipment(uint8_t idx, bool available, const String& uid,
                     const String& name, const String& eventId);
bool logTransaction(uint8_t idx, const String& uid, const String& name,
                    const String& type, const String& status,
                    const String& note, int64_t currentDueAt);
bool insideBorrowingHours(String& why);

String boolField(FirebaseJson& j, const String& path);
String stringField(FirebaseJson& j, const String& path);
int64_t intField(FirebaseJson& j, const String& path);

// =============================================================================
//  ── SETUP ────────────────────────────────────────────────────────────────
// =============================================================================

void setup() {
    Serial.begin(115200);
    delay(500);
    Serial.println("\n=== SmartDock Firmware Booting ===");

    setupPins();
    setupWiFi();
    setupTime();
    setupFirebase();
    loadPolicy();

    SPI.begin();
    rfid.PCD_Init();
    rfid.PCD_DumpVersionToSerial();
    Serial.println("[RFID] MFRC522 initialised.");

    initBoxStates();
    Serial.println("[BOOT] Ready.\n");
}

void setupPins() {
    for (int i = 0; i < ACTIVE_BOXES; i++) {
        pinMode(IR_PINS[i],   INPUT);
        pinMode(LED_GREEN[i], OUTPUT);
        pinMode(LED_RED[i],   OUTPUT);
        digitalWrite(LED_GREEN[i], LOW);
        digitalWrite(LED_RED[i],   LOW);
    }
    pinMode(PIN_BUZZER, OUTPUT);
    digitalWrite(PIN_BUZZER, LOW);
}

void setupWiFi() {
    Serial.printf("[WiFi] Connecting to %s", WIFI_SSID);
    WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
    uint8_t attempts = 0;
    while (WiFi.status() != WL_CONNECTED && attempts < 40) {
        delay(500); Serial.print(".");
        attempts++;
    }
    if (WiFi.status() == WL_CONNECTED)
        Serial.printf("\n[WiFi] Connected. IP: %s\n", WiFi.localIP().toString().c_str());
    else
        Serial.println("\n[WiFi] FAILED - continuing offline.");
}

void setupTime() {
    configTime(TZ_OFFSET_SEC, 0, "pool.ntp.org", "time.nist.gov");
    Serial.print("[NTP] Syncing time");
    uint8_t attempts = 0;
    while (!timeReady && attempts < 30) {
        time_t now = time(nullptr);
        if (now > 1600000000) { timeReady = true; break; }
        delay(500); Serial.print(".");
        attempts++;
    }
    Serial.printf("\n[NTP] %s\n", timeReady ? "Ready." : "Not synced (writes may be rejected).");
}

void setupFirebase() {
    fbConfig.api_key               = FIREBASE_API_KEY;
    fbConfig.token_status_callback = tokenStatusCallback;
    fbAuth.user.email              = FIREBASE_DEVICE_EMAIL;
    fbAuth.user.password           = FIREBASE_DEVICE_PASSWORD;
    Firebase.begin(&fbConfig, &fbAuth);
    Firebase.reconnectWiFi(true);
    Serial.println("[Firebase] Authenticating...");
    uint8_t attempts = 0;
    while (!Firebase.ready() && attempts < 20) { delay(500); Serial.print("."); attempts++; }
    firebaseReady = Firebase.ready();
    Serial.printf("\n[Firebase] %s\n", firebaseReady ? "Ready." : "Not ready.");
}

void loadPolicy() {
    if (!firebaseReady) return;
    FirebaseJson doc;
    if (!firestoreGetDoc("appConfig/borrowingPolicy", doc)) {
        Serial.println("[Policy] Using defaults (document not found).");
        return;
    }

    String enabled = boolField(doc, "fields/borrowingEnabled/booleanValue");
    if (enabled.length()) policy.borrowingEnabled = (enabled == "true");

    int64_t minutes = intField(doc, "fields/defaultMaxDurationMinutes/integerValue");
    if (minutes >= 15 && minutes <= 480) policy.maxDurationMs = (uint32_t)minutes * 60000UL;

    String open = stringField(doc, "fields/openTime/stringValue");
    String cutoff = stringField(doc, "fields/borrowingCutoff/stringValue");
    if (open.length() >= 5)   policy.openMinutes = open.substring(0, 2).toInt() * 60 + open.substring(3, 5).toInt();
    if (cutoff.length() >= 5) policy.borrowCutoffMinutes = cutoff.substring(0, 2).toInt() * 60 + cutoff.substring(3, 5).toInt();

    // allowedDays array (1=Monday .. 7=Sunday)
    uint8_t mask = 0;
    for (int i = 0; i < 7; i++) {
        int64_t v = intField(doc, "fields/allowedDays/arrayValue/values/[" + String(i) + "]/integerValue");
        if (v >= 1 && v <= 7) mask |= (1 << (v - 1));
    }
    if (mask != 0) policy.allowedDayMask = mask;

    policy.loaded = true;
    Serial.printf("[Policy] enabled=%d max=%lumin window=%02u:%02u-%02u:%02u\n",
        policy.borrowingEnabled, policy.maxDurationMs / 60000UL,
        policy.openMinutes / 60, policy.openMinutes % 60,
        policy.borrowCutoffMinutes / 60, policy.borrowCutoffMinutes % 60);
}

void initBoxStates() {
    Serial.println("[INIT] Reading initial box states:");
    for (int i = 0; i < ACTIVE_BOXES; i++) {
        bool present = (digitalRead(IR_PINS[i]) == LOW);
        boxes[i] = { (uint8_t)i, present, present, 0, present, "" };
        setLED(i, present);
        Serial.printf("  Box %d: %s\n", i + 1, present ? "PRESENT (green)" : "ABSENT (red)");
        if (firebaseReady) writeBoxTelemetry(i);
    }
}

// =============================================================================
//  ── MAIN LOOP ────────────────────────────────────────────────────────────
// =============================================================================

void loop() {
    loopRFID();
    loopBoxes();
    loopBuzzer();
    loopHeartbeat();
}

void loopHeartbeat() {
    if (millis() - lastHeartbeatAt < HEARTBEAT_MS) return;
    lastHeartbeatAt = millis();
    for (int i = 0; i < ACTIVE_BOXES; i++) writeBoxTelemetry(i);
}

// =============================================================================
//  ── RFID LOOP ────────────────────────────────────────────────────────────
// =============================================================================

void loopRFID() {
    if (!rfid.PICC_IsNewCardPresent()) return;
    if (!rfid.PICC_ReadCardSerial())   return;

    String uid = "";
    for (uint8_t i = 0; i < rfid.uid.size; i++) {
        if (rfid.uid.uidByte[i] < 0x10) uid += "0";
        uid += String(rfid.uid.uidByte[i], HEX);
    }
    uid.toUpperCase();

    Serial.printf("\n[RFID] Card scanned: %s\n", uid.c_str());
    rfid.PICC_HaltA();
    rfid.PCD_StopCrypto1();

    handleRFIDTap(uid);
}

void handleRFIDTap(const String& rfidUid) {
    String borrowerUid;
    if (!lookupCard(rfidUid, borrowerUid)) {
        Serial.printf("[RFID] Denied: card %s is not active/registered.\n", rfidUid.c_str());
        startBuzz(BuzzPattern::LONG_BEEP);
        logTransaction(0, "", "", "alert", "ALERT", "INVALID_CARD", 0);
        return;
    }

    String borrowerName;
    bool eligible = false;
    String denyReason;
    int activeLoans = 0;
    bool overdue = false;

    if (!loadBorrower(borrowerUid, borrowerName, eligible, denyReason, activeLoans, overdue)) {
        Serial.println("[RFID] Denied: borrower profile unavailable.");
        startBuzz(BuzzPattern::LONG_BEEP);
        logTransaction(0, borrowerUid, "", "alert", "ALERT", "PROFILE_MISSING", 0);
        return;
    }

    // Return path: borrower already owns a box in this tower.
    int8_t returnBox = -1;
    for (int i = 0; i < ACTIVE_BOXES; i++) {
        if (boxes[i].currentBorrowerUid == borrowerUid) { returnBox = i; break; }
    }

    if (returnBox >= 0) {
        // Returns stay allowed regardless of borrowing hours/enabled flag.
        openSession(returnBox, true, borrowerUid, borrowerName);
        startBuzz(BuzzPattern::OK_BEEP);
        return;
    }

    // Borrow path.
    String hoursWhy;
    if (!eligible) {
        Serial.printf("[RFID] Denied: %s\n", denyReason.c_str());
        startBuzz(BuzzPattern::DENY_2);
        logTransaction(0, borrowerUid, borrowerName, "alert", "ALERT",
                       "INELIGIBLE:" + denyReason, 0);
        return;
    }
    if (!insideBorrowingHours(hoursWhy)) {
        Serial.printf("[RFID] Denied: %s\n", hoursWhy.c_str());
        startBuzz(BuzzPattern::DENY_2);
        logTransaction(0, borrowerUid, borrowerName, "alert", "ALERT",
                       "INELIGIBLE:" + hoursWhy, 0);
        return;
    }

    int8_t borrowBox = -1;
    for (int i = 0; i < ACTIVE_BOXES; i++) {
        if (boxes[i].available) { borrowBox = i; break; }
    }
    if (borrowBox < 0) {
        Serial.println("[RFID] Denied: no available box.");
        startBuzz(BuzzPattern::DENY_2);
        logTransaction(0, borrowerUid, borrowerName, "alert", "ALERT", "NO_AVAILABLE_BOX", 0);
        return;
    }

    openSession(borrowBox, false, borrowerUid, borrowerName);
    startBuzz(BuzzPattern::OK_BEEP);
}

// =============================================================================
//  ── SESSION ──────────────────────────────────────────────────────────────
// =============================================================================

void openSession(int8_t idx, bool isReturn, const String& uid, const String& name) {
    session.active      = true;
    session.targetBox   = idx;
    session.isReturn    = isReturn;
    session.borrowerUid = uid;
    session.borrowerName = name;
    session.startedAt   = millis();
    session.expiresAt   = session.startedAt + SESSION_WINDOW_MS;
    session.sessionId   = String(getEpochMs()) + "-" + String(idx + 1);

    Serial.printf("[SESSION] Box %d %s window open for %s (60s)\n",
        idx + 1, isReturn ? "RETURN" : "BORROW", name.c_str());

    if (firebaseReady) {
        String docPath = "boxes/" + getBoxDocId(idx);
        FirebaseJson tap;
        tap.set("fields/pendingRfidUid/stringValue", uid);
        tap.set("fields/rfidTapAt/integerValue",     String(getEpochMs()));
        tap.set("fields/sessionId/stringValue",      session.sessionId);
        String mask = "pendingRfidUid,rfidTapAt,sessionId";
        Firebase.Firestore.patchDocument(&fbdo, FIREBASE_PROJECT_ID, "",
            docPath.c_str(), tap.raw(), mask.c_str());
    }
}

void closeSession(bool committed) {
    if (!session.active) return;
    uint8_t idx = session.targetBox >= 0 ? (uint8_t)session.targetBox : 0;
    String docPath = "boxes/" + getBoxDocId(idx);

    session.active = false;
    session.targetBox = -1;
    session.borrowerUid = "";
    session.borrowerName = "";
    session.sessionId = "";

    if (committed && firebaseReady) {
        FirebaseJson clear;
        clear.set("fields/pendingRfidUid/stringValue", "");
        clear.set("fields/rfidTapAt/integerValue",     "0");
        clear.set("fields/sessionId/stringValue",      "");
        String mask = "pendingRfidUid,rfidTapAt,sessionId";
        Firebase.Firestore.patchDocument(&fbdo, FIREBASE_PROJECT_ID, "",
            docPath.c_str(), clear.raw(), mask.c_str());
    }
}

// =============================================================================
//  ── BOX LOOP ─────────────────────────────────────────────────────────────
// =============================================================================

void loopBoxes() {
    uint32_t now = millis();

    for (int i = 0; i < ACTIVE_BOXES; i++) {
        Box& box = boxes[i];

        bool raw = (digitalRead(IR_PINS[i]) == LOW);
        if (raw != box.irRaw) { box.irRaw = raw; box.irChangeAt = now; }

        if (box.irRaw != box.irStable && (now - box.irChangeAt) >= IR_DEBOUNCE_MS) {
            bool prev = box.irStable;
            box.irStable = box.irRaw;
            box.available = box.irStable;

            Serial.printf("[IR] Box %d: %s -> %s\n", i + 1,
                prev ? "PRESENT" : "ABSENT", box.irStable ? "PRESENT" : "ABSENT");

            setLED(i, box.irStable);

            if (session.active && session.targetBox == i &&
                (long)(millis() - session.expiresAt) < 0) {

                if (!session.isReturn && prev && !box.irStable) {
                    onBorrow(i, session.borrowerUid, session.borrowerName);
                } else if (session.isReturn && !prev && box.irStable) {
                    onReturn(i, session.borrowerUid, session.borrowerName);
                } else {
                    // Wrong direction for this session.
                    startBuzz(BuzzPattern::DENY_3);
                    logTransaction(i, session.borrowerUid, session.borrowerName,
                                   "alert", "ALERT", "WRONG_DIRECTION", 0);
                    closeSession(true);
                }
            } else if (session.active && session.targetBox != i) {
                startBuzz(BuzzPattern::ALARM);
                logTransaction(i, session.borrowerUid, session.borrowerName,
                               "alert", "ALERT", "MULTI_BOX_SESSION", 0);
                closeSession(true);
            } else {
                onUnauthorisedChange(i);
            }
        }
    }

    if (session.active && (long)(millis() - session.expiresAt) >= 0) {
        Serial.printf("[SESSION] Box %d window expired.\n", session.targetBox + 1);
        closeSession(true);
    }
}

// =============================================================================
//  ── COMMIT HANDLERS ──────────────────────────────────────────────────────
// =============================================================================

void onBorrow(uint8_t idx, const String& uid, const String& name) {
    int64_t now = (int64_t)getEpochMs();
    int64_t due = now + (int64_t)policy.maxDurationMs;

    boxes[idx].currentBorrowerUid = uid;
    boxes[idx].available = false;

    updateEquipment(idx, false, uid, name, session.sessionId);
    logTransaction(idx, uid, name, "borrow", "ACTIVE", "", due);
    closeSession(true);

    Serial.printf("[BORROW] Box %d by %s, due=%lld\n", idx + 1, name.c_str(), (long long)due);
    startBuzz(BuzzPattern::OK_BEEP);
}

void onReturn(uint8_t idx, const String& uid, const String& name) {
    boxes[idx].currentBorrowerUid = "";
    boxes[idx].available = true;

    updateEquipment(idx, true, "", "", session.sessionId);
    logTransaction(idx, uid, name, "return", "COMPLETED", "", 0);
    closeSession(true);

    Serial.printf("[RETURN] Box %d by %s\n", idx + 1, name.c_str());
    startBuzz(BuzzPattern::OK_BEEP);
}

void onUnauthorisedChange(uint8_t idx) {
    Serial.printf("[ALARM] Box %d changed without an RFID session.\n", idx + 1);
    startBuzz(BuzzPattern::ALARM);
    if (firebaseReady) writeBoxTelemetry(idx);
    logTransaction(idx, "", "", "alert", "ALERT", "UNAUTHORIZED_CHANGE", 0);
}

// =============================================================================
//  ── LED ──────────────────────────────────────────────────────────────────
// =============================================================================

void setLED(uint8_t idx, bool itemPresent) {
    digitalWrite(LED_GREEN[idx], itemPresent ? HIGH : LOW);
    digitalWrite(LED_RED[idx],   itemPresent ? LOW  : HIGH);
}

// =============================================================================
//  ── BUZZER STATE MACHINE ─────────────────────────────────────────────────
// =============================================================================

void loopBuzzer() {
    if (buzzer.pattern == BuzzPattern::NONE) return;

    uint32_t now = millis();
    uint32_t onMs = 0, offMs = 0;
    uint8_t  totalReps = 1;

    switch (buzzer.pattern) {
        case BuzzPattern::OK_BEEP:   onMs = 100;  offMs = 0;   totalReps = 1;  break;
        case BuzzPattern::LONG_BEEP: onMs = 1000; offMs = 0;   totalReps = 1;  break;
        case BuzzPattern::DENY_2:    onMs = 350;  offMs = 150; totalReps = 2;  break;
        case BuzzPattern::DENY_3:    onMs = 120;  offMs = 120; totalReps = 3;  break;
        case BuzzPattern::ALARM:     onMs = 150;  offMs = 150; totalReps = 10; break;
        default: break;
    }

    uint32_t phase = buzzer.buzzing ? onMs : offMs;
    if (now - buzzer.changedAt < phase) return;

    if (buzzer.buzzing) {
        digitalWrite(PIN_BUZZER, LOW);
        buzzer.buzzing   = false;
        buzzer.repsDone++;
        buzzer.changedAt = now;
        if (buzzer.repsDone >= totalReps) buzzer.pattern = BuzzPattern::NONE;
    } else if (buzzer.repsDone < totalReps) {
        digitalWrite(PIN_BUZZER, HIGH);
        buzzer.buzzing   = true;
        buzzer.changedAt = now;
    }
}

void startBuzz(BuzzPattern pattern) {
    if (pattern == BuzzPattern::OK_BEEP && buzzer.pattern == BuzzPattern::ALARM) return;
    digitalWrite(PIN_BUZZER, LOW);
    buzzer.pattern   = pattern;
    buzzer.repsDone  = 0;
    buzzer.buzzing   = true;
    buzzer.changedAt = millis();
    digitalWrite(PIN_BUZZER, HIGH);
}

// =============================================================================
//  ── TIME HELPERS ─────────────────────────────────────────────────────────
// =============================================================================

uint64_t getEpochMs() {
    time_t now = time(nullptr);
    if (now < 1600000000) return 0;
    return (uint64_t)now * 1000ULL;
}

uint32_t getLocalMinutesNow() {
    time_t now = time(nullptr);
    struct tm tmNow;
    localtime_r(&now, &tmNow);
    return (uint32_t)tmNow.tm_hour * 60 + tmNow.tm_min;
}

uint8_t getLocalWeekdayNow() {
    time_t now = time(nullptr);
    struct tm tmNow;
    localtime_r(&now, &tmNow);
    return tmNow.tm_wday == 0 ? 7 : (uint8_t)tmNow.tm_wday;
}

bool insideBorrowingHours(String& why) {
    if (!policy.loaded) return true;   // fail-open only when config unavailable
    if (!policy.borrowingEnabled) { why = "BORROWING_DISABLED"; return false; }
    uint8_t day = getLocalWeekdayNow();
    if (!(policy.allowedDayMask & (1 << (day - 1)))) { why = "CLOSED_TODAY"; return false; }
    uint32_t minute = getLocalMinutesNow();
    if (minute < policy.openMinutes || minute > policy.borrowCutoffMinutes) {
        why = "OUTSIDE_HOURS"; return false;
    }
    return true;
}

// =============================================================================
//  ── FIRESTORE HELPERS ────────────────────────────────────────────────────
// =============================================================================

String getBoxDocId(uint8_t idx) {
    String n = String(idx + 1);
    if (n.length() < 2) n = "0" + n;
    return "box_" + n;
}

String boolField(FirebaseJson& j, const String& path) {
    FirebaseJsonData d;
    if (j.get(d, path) && d.type != "undefined") return d.to<String>();
    return "";
}

String stringField(FirebaseJson& j, const String& path) {
    FirebaseJsonData d;
    if (j.get(d, path) && d.type != "undefined") return d.to<String>();
    return "";
}

int64_t intField(FirebaseJson& j, const String& path) {
    FirebaseJsonData d;
    if (j.get(d, path) && d.type != "undefined") return d.to<int64_t>();
    return 0;
}

bool firestoreGetDoc(const String& docPath, FirebaseJson& out) {
    if (!Firebase.Firestore.getDocument(&fbdo, FIREBASE_PROJECT_ID, "", docPath.c_str())) {
        Serial.printf("[Firestore] GET %s failed: %s\n", docPath.c_str(), fbdo.errorReason().c_str());
        return false;
    }
    out.setJsonData(fbdo.payload());
    return true;
}

bool firestoreQueryCollection(const String& collection, const String& field,
                              const String& value, FirebaseJson& out) {
    FirebaseJson query;
    query.set("from/[0]/collectionId",               collection);
    query.set("where/fieldFilter/field/fieldPath",   field);
    query.set("where/fieldFilter/op",                "EQUAL");
    query.set("where/fieldFilter/value/stringValue", value);
    if (!Firebase.Firestore.runQuery(&fbdo, FIREBASE_PROJECT_ID, "", "", &query)) {
        Serial.printf("[Firestore] QUERY %s failed: %s\n", collection.c_str(), fbdo.errorReason().c_str());
        return false;
    }
    out.setJsonData(fbdo.payload());
    return true;
}

bool lookupCard(const String& uid, String& borrowerUid) {
    if (!firebaseReady) return false;
    FirebaseJson resp;
    if (!firestoreQueryCollection("rfidCards", "uid", uid, resp)) return false;

    String docName = stringField(resp, "[0]/document/name");
    if (docName.length() == 0) return false;

    String status = stringField(resp, "[0]/document/fields/status/stringValue");
    if (status != "ACTIVE") return false;

    borrowerUid = stringField(resp, "[0]/document/fields/borrowerUid/stringValue");
    return borrowerUid.length() > 0;
}

bool loadBorrower(const String& uid, String& fullName, bool& eligible,
                  String& denyReason, int& activeLoans, bool& overdue) {
    if (!firebaseReady) return false;

    FirebaseJson doc;
    if (!firestoreGetDoc("users/" + uid, doc)) return false;

    String account = stringField(doc, "fields/accountStatus/stringValue");
    String rfidStatus = stringField(doc, "fields/rfidStatus/stringValue");
    String flagged = boolField(doc, "fields/flagged/booleanValue");

    String first = stringField(doc, "fields/firstName/stringValue");
    String last  = stringField(doc, "fields/lastName/stringValue");
    fullName = first;
    if (last.length()) { if (fullName.length()) fullName += " "; fullName += last; }
    if (!fullName.length()) fullName = "Unknown";

    eligible = (account == "ACTIVE" || account == "active")
            && (rfidStatus == "ACTIVE" || rfidStatus == "active")
            && flagged != "true";
    denyReason = eligible ? "" : "ACCOUNT_NOT_ACTIVE";

    // Count this borrower's active loans and detect overdue state.
    activeLoans = 0;
    overdue = false;
    FirebaseJson loans;
    FirebaseJson query;
    query.set("from/[0]/collectionId",             "equipment");
    query.set("where/fieldFilter/field/fieldPath", "borrowedBy");
    query.set("where/fieldFilter/op",              "EQUAL");
    query.set("where/fieldFilter/value/stringValue", uid);
    if (Firebase.Firestore.runQuery(&fbdo, FIREBASE_PROJECT_ID, "", "", &query)) {
        loans.setJsonData(fbdo.payload());
        int64_t now = (int64_t)getEpochMs();
        for (int i = 0; i < 20; i++) {
            String docName = stringField(loans, "[" + String(i) + "]/document/name");
            if (docName.length() == 0) break;
            String status = stringField(loans, "[" + String(i) + "]/document/fields/status/stringValue");
            if (status != "borrowed") continue;
            activeLoans++;
            int64_t dueAt = intField(loans, "[" + String(i) + "]/document/fields/dueAt/integerValue");
            if (dueAt > 0 && now > dueAt) overdue = true;
        }
    }

    if (eligible && overdue) {
        eligible = false;
        denyReason = "OVERDUE_RESTRICTED";
    }
    if (eligible && activeLoans >= 1) {
        eligible = false;
        denyReason = "MAX_ACTIVE_LOANS";
    }
    return true;
}

bool loadActiveLoanBox(const String& uid, String& equipmentId) {
    if (!firebaseReady) return false;
    FirebaseJson loans;
    FirebaseJson query;
    query.set("from/[0]/collectionId",             "equipment");
    query.set("where/fieldFilter/field/fieldPath", "borrowedBy");
    query.set("where/fieldFilter/op",              "EQUAL");
    query.set("where/fieldFilter/value/stringValue", uid);
    if (!Firebase.Firestore.runQuery(&fbdo, FIREBASE_PROJECT_ID, "", "", &query)) return false;
    loans.setJsonData(fbdo.payload());

    for (int i = 0; i < 20; i++) {
        String docName = stringField(loans, "[" + String(i) + "]/document/name");
        if (docName.length() == 0) break;
        String status = stringField(loans, "[" + String(i) + "]/document/fields/status/stringValue");
        if (status != "borrowed") continue;
        equipmentId = docName.substring(docName.lastIndexOf('/') + 1);
        return true;
    }
    return false;
}

void writeBoxTelemetry(uint8_t idx) {
    if (!firebaseReady) return;
    String docPath = "boxes/" + getBoxDocId(idx);
    FirebaseJson content;
    content.set("fields/id/stringValue",                       getBoxDocId(idx));
    content.set("fields/itemName/stringValue",                 "Box " + String(idx + 1));
    content.set("fields/isAvailable/booleanValue",             boxes[idx].available);
    content.set("fields/sensorPresent/booleanValue",           boxes[idx].irStable);
    content.set("fields/currentBorrowerUid/stringValue",       boxes[idx].currentBorrowerUid);
    content.set("fields/pendingRfidUid/stringValue",           session.active && session.targetBox == (int8_t)idx ? session.borrowerUid : "");
    content.set("fields/rfidTapAt/integerValue",               String(session.active && session.targetBox == (int8_t)idx ? getEpochMs() : 0));
    content.set("fields/sessionId/stringValue",                session.active && session.targetBox == (int8_t)idx ? session.sessionId : "");
    content.set("fields/lastUpdated/integerValue",             String(getEpochMs()));
    content.set("fields/deviceOnlineAt/integerValue",          String(getEpochMs()));
    content.set("fields/health/stringValue",                   "OK");

    String mask = "id,itemName,isAvailable,sensorPresent,currentBorrowerUid,"
                  "pendingRfidUid,rfidTapAt,sessionId,lastUpdated,deviceOnlineAt,health";
    bool ok = Firebase.Firestore.patchDocument(&fbdo, FIREBASE_PROJECT_ID, "",
        docPath.c_str(), content.raw(), mask.c_str());
    if (!ok) {
        Firebase.Firestore.createDocument(&fbdo, FIREBASE_PROJECT_ID, "",
            "boxes", getBoxDocId(idx).c_str(), content.raw(), "");
    }
}

bool updateEquipment(uint8_t idx, bool available, const String& uid,
                     const String& name, const String& eventId) {
    if (!firebaseReady) return false;

    int64_t now = (int64_t)getEpochMs();
    int64_t due = available ? 0 : now + (int64_t)policy.maxDurationMs;
    String docPath = "equipment/" + getBoxDocId(idx);

    FirebaseJson content;
    content.set("fields/status/stringValue",            available ? "available" : "borrowed");
    content.set("fields/borrowedBy/stringValue",        available ? "" : uid);
    content.set("fields/borrowedByName/stringValue",    available ? "" : name);
    content.set("fields/borrowedAt/integerValue",       String(available ? 0 : now));
    content.set("fields/dueAt/integerValue",            String(due));
    content.set("fields/originalDueAt/integerValue",    String(due));
    content.set("fields/currentDueAt/integerValue",     String(due));
    content.set("fields/extensionCount/integerValue",   available ? "0" : "0");
    content.set("fields/sensorPresent/booleanValue",    available);
    content.set("fields/lastEventId/stringValue",       eventId);
    content.set("fields/lastEventSource/stringValue",   "tower");

    String mask = "status,borrowedBy,borrowedByName,borrowedAt,dueAt,"
                  "originalDueAt,currentDueAt,extensionCount,sensorPresent,"
                  "lastEventId,lastEventSource";
    bool ok = Firebase.Firestore.patchDocument(&fbdo, FIREBASE_PROJECT_ID, "",
        docPath.c_str(), content.raw(), mask.c_str());
    if (!ok) {
        Serial.printf("[Firestore] equipment %s PATCH failed: %s (creating)\n",
            docPath.c_str(), fbdo.errorReason().c_str());
        FirebaseJson seed;
        seed.set("fields/name/stringValue",             "Box " + String(idx + 1));
        seed.set("fields/category/stringValue",         "Uncategorised");
        seed.set("fields/boxNumber/integerValue",       String(idx + 1));
        seed.set("fields/status/stringValue",           available ? "available" : "borrowed");
        seed.set("fields/borrowedBy/stringValue",       available ? "" : uid);
        seed.set("fields/borrowedByName/stringValue",   available ? "" : name);
        seed.set("fields/borrowedAt/integerValue",      String(available ? 0 : now));
        seed.set("fields/dueAt/integerValue",           String(due));
        seed.set("fields/originalDueAt/integerValue",   String(due));
        seed.set("fields/currentDueAt/integerValue",    String(due));
        seed.set("fields/extensionCount/integerValue",  "0");
        seed.set("fields/sensorPresent/booleanValue",   available);
        seed.set("fields/lastEventId/stringValue",      eventId);
        seed.set("fields/lastEventSource/stringValue",  "tower");
        return Firebase.Firestore.createDocument(&fbdo, FIREBASE_PROJECT_ID, "",
            "equipment", getBoxDocId(idx).c_str(), seed.raw(), "");
    }
    return ok;
}

bool logTransaction(uint8_t idx, const String& uid, const String& name,
                    const String& type, const String& status,
                    const String& note, int64_t currentDueAt) {
    if (!firebaseReady) return false;

    String equipmentId = getBoxDocId(idx);
    FirebaseJson content;
    content.set("fields/uid/stringValue",             uid);
    content.set("fields/userName/stringValue",        name);
    content.set("fields/equipmentId/stringValue",     equipmentId);
    content.set("fields/equipmentName/stringValue",   "Box " + String(idx + 1));
    content.set("fields/boxNumber/integerValue",      String(idx + 1));
    content.set("fields/type/stringValue",            type);
    content.set("fields/timestamp/integerValue",      String(getEpochMs()));
    content.set("fields/status/stringValue",          status);
    content.set("fields/source/stringValue",          "tower");
    content.set("fields/sessionId/stringValue",       session.sessionId);
    content.set("fields/deviceId/stringValue",        FIREBASE_DEVICE_EMAIL);
    content.set("fields/originalDueAt/integerValue",  String(currentDueAt));
    content.set("fields/currentDueAt/integerValue",   String(currentDueAt));
    content.set("fields/extensionCount/integerValue", "0");
    content.set("fields/note/stringValue",            note);

    String emptyId = "";
    bool ok = Firebase.Firestore.createDocument(&fbdo, FIREBASE_PROJECT_ID, "",
        "transactions", emptyId.c_str(), content.raw(), "");

    Serial.printf("[Firestore] transaction %s %s: %s\n",
        type.c_str(), ok ? "OK" : fbdo.errorReason().c_str());
    return ok;
}
