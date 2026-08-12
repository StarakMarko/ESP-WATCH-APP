#include <Arduino.h>
#include <OLEDDisplay.h>
#include <OLEDDisplayFonts.h>
#include <OLEDDisplayUi.h>
#include <SSD1306Wire.h>
#include <TimeLib.h>
#include <time.h>
#include <Preferences.h>
#include <NimBLEDevice.h>

// --- !!! ЗАХИСТ ВІД ПЕРЕЗАВАНТАЖЕНЬ !!! ---
#include "soc/soc.h"
#include "soc/rtc_cntl_reg.h"

// --- НАЛАШТУВАННЯ ЧАСУ ---
const char *tzInfo = "EET-2EEST,M3.5.0/3,M10.5.0/4";

#define I2C_SDA 44
#define I2C_SCL 43
SSD1306Wire display(0x3c, I2C_SDA, I2C_SCL);

#define BUTTON_LEFT_PIN GPIO_NUM_3
#define BUTTON_RIGHT_PIN GPIO_NUM_1
#define BUTTON_PREV_PIN GPIO_NUM_5
#define BUTTON_NEXT_PIN GPIO_NUM_6
#define BATTERY_PIN GPIO_NUM_8

const float R1 = 67000.0;
const float R2 = 67000.0;
const float ADC_MAX_VOLTAGE = 3.3;
const int ADC_RESOLUTION = 4095;

// --- BLE UUIDs ---
#define SERVICE_UUID "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
#define DATA_CHAR_UUID "beb5483e-36e1-4688-b7f5-ea07361b26a8"
#define SETTINGS_CHAR_UUID "a1b2c3d4-e5f6-7890-1234-56789abcdef0"

// --- СТРУКТУРА ДАНИХ ---
struct PersistentData
{
  uint32_t magic;
  char lastBG[10];
  char lastDirection[20];
  int lastDelta;
  time_t lastBGSDateTime;
  bool hasLastData;
  bool hasWeatherData;
  time_t lastWeatherFetchTime;
  int weatherCodes[5];
  float tempMax[5];
  float tempMin[5];
  time_t weatherDates[5];
  time_t lastSuccessfulFetchTime;
  float lastBatteryVoltage;
  int savedScreen;
  int screenTimeoutMs;
  bool nightMode;
};

PersistentData rtcData;
#define DATA_MAGIC 0xCAFEBABE
Preferences preferences;

// --- СТАТУСИ ---
String currentBleStatus = "WAIT"; // WAIT, CONN, OK, ERR, TIME OK
volatile bool screenNeedsUpdate = true;
int weatherDayOffset = 0;

// --- ПОВНА ТАБЛИЦЯ ASCII РЕТРО-ШРИФТУ 5x7 ---
const uint8_t font5x7[95][5] PROGMEM = {
    {0x00, 0x00, 0x00, 0x00, 0x00}, {0x00, 0x00, 0x2f, 0x00, 0x00}, {0x00, 0x07, 0x00, 0x07, 0x00}, {0x14, 0x7f, 0x14, 0x7f, 0x14}, {0x24, 0x2a, 0x7f, 0x2a, 0x12}, {0x23, 0x13, 0x08, 0x64, 0x62}, {0x36, 0x49, 0x55, 0x22, 0x50}, {0x00, 0x05, 0x03, 0x00, 0x00}, {0x00, 0x1c, 0x22, 0x41, 0x00}, {0x00, 0x41, 0x22, 0x1c, 0x00}, {0x14, 0x08, 0x3e, 0x08, 0x14}, {0x08, 0x08, 0x3e, 0x08, 0x08}, {0x00, 0x00, 0x50, 0x30, 0x00}, {0x08, 0x08, 0x08, 0x08, 0x08}, {0x00, 0x60, 0x60, 0x00, 0x00}, {0x20, 0x10, 0x08, 0x04, 0x02}, {0x3e, 0x51, 0x49, 0x45, 0x3e}, {0x00, 0x42, 0x7f, 0x40, 0x00}, {0x42, 0x61, 0x51, 0x49, 0x46}, {0x21, 0x41, 0x45, 0x4b, 0x31}, {0x18, 0x14, 0x12, 0x7f, 0x10}, {0x27, 0x45, 0x45, 0x45, 0x39}, {0x3c, 0x4a, 0x49, 0x49, 0x30}, {0x01, 0x71, 0x09, 0x05, 0x03}, {0x36, 0x49, 0x49, 0x49, 0x36}, {0x06, 0x49, 0x49, 0x29, 0x1e}, {0x00, 0x36, 0x36, 0x00, 0x00}, {0x00, 0x56, 0x36, 0x00, 0x00}, {0x08, 0x14, 0x22, 0x41, 0x00}, {0x14, 0x14, 0x14, 0x14, 0x14}, {0x00, 0x41, 0x22, 0x14, 0x08}, {0x02, 0x01, 0x51, 0x09, 0x06}, {0x32, 0x49, 0x79, 0x41, 0x3e}, {0x7e, 0x11, 0x11, 0x11, 0x7e}, {0x7f, 0x49, 0x49, 0x49, 0x36}, {0x3e, 0x41, 0x41, 0x41, 0x22}, {0x7f, 0x41, 0x41, 0x22, 0x1c}, {0x7f, 0x49, 0x49, 0x49, 0x41}, {0x7f, 0x09, 0x09, 0x09, 0x01}, {0x3e, 0x41, 0x49, 0x49, 0x7a}, {0x7f, 0x08, 0x08, 0x08, 0x7f}, {0x00, 0x41, 0x7f, 0x41, 0x00}, {0x20, 0x40, 0x41, 0x3f, 0x01}, {0x7f, 0x08, 0x14, 0x22, 0x41}, {0x7f, 0x40, 0x40, 0x40, 0x40}, {0x7f, 0x02, 0x0c, 0x02, 0x7f}, {0x7f, 0x04, 0x08, 0x10, 0x7f}, {0x3e, 0x41, 0x41, 0x41, 0x3e}, {0x7f, 0x09, 0x09, 0x09, 0x06}, {0x3e, 0x41, 0x51, 0x21, 0x5e}, {0x7f, 0x09, 0x19, 0x29, 0x46}, {0x46, 0x49, 0x49, 0x49, 0x31}, {0x01, 0x01, 0x7f, 0x01, 0x01}, {0x3f, 0x40, 0x40, 0x40, 0x3f}, {0x1f, 0x20, 0x40, 0x20, 0x1f}, {0x3f, 0x40, 0x38, 0x40, 0x3f}, {0x63, 0x14, 0x08, 0x14, 0x63}, {0x07, 0x08, 0x70, 0x08, 0x07}, {0x61, 0x51, 0x49, 0x45, 0x43}, {0x00, 0x7f, 0x41, 0x41, 0x00}, {0x02, 0x04, 0x08, 0x10, 0x20}, {0x00, 0x41, 0x41, 0x7f, 0x00}, {0x04, 0x02, 0x01, 0x02, 0x04}, {0x40, 0x40, 0x40, 0x40, 0x40}, {0x00, 0x01, 0x02, 0x04, 0x00}, {0x20, 0x54, 0x54, 0x54, 0x78}, {0x7f, 0x48, 0x44, 0x44, 0x38}, {0x38, 0x44, 0x44, 0x44, 0x20}, {0x38, 0x44, 0x44, 0x48, 0x7f}, {0x38, 0x54, 0x54, 0x54, 0x18}, {0x08, 0x7e, 0x09, 0x01, 0x02}, {0x0c, 0x52, 0x52, 0x52, 0x3e}, {0x7f, 0x08, 0x04, 0x04, 0x78}, {0x00, 0x44, 0x7d, 0x40, 0x00}, {0x20, 0x40, 0x44, 0x3d, 0x00}, {0x7f, 0x10, 0x28, 0x44, 0x00}, {0x00, 0x41, 0x7f, 0x40, 0x00}, {0x7c, 0x04, 0x18, 0x04, 0x78}, {0x7c, 0x08, 0x04, 0x04, 0x78}, {0x38, 0x44, 0x44, 0x44, 0x38}, {0x7c, 0x14, 0x14, 0x14, 0x08}, {0x08, 0x14, 0x14, 0x18, 0x7c}, {0x7c, 0x08, 0x04, 0x04, 0x08}, {0x48, 0x54, 0x54, 0x54, 0x20}, {0x04, 0x3f, 0x44, 0x40, 0x20}, {0x3c, 0x40, 0x40, 0x20, 0x7c}, {0x1c, 0x20, 0x40, 0x20, 0x1c}, {0x3c, 0x40, 0x30, 0x40, 0x3c}, {0x44, 0x28, 0x10, 0x28, 0x44}, {0x0c, 0x50, 0x50, 0x50, 0x3c}, {0x44, 0x64, 0x54, 0x4c, 0x44}, {0x00, 0x08, 0x36, 0x41, 0x00}, {0x00, 0x00, 0x7f, 0x00, 0x00}, {0x00, 0x41, 0x36, 0x08, 0x00}, {0x10, 0x08, 0x10, 0x08, 0x00}};

// --- Helper Functions ---
float getBatteryVoltage()
{
  float calibration_factor = 1.0752;
  int analogValue = analogRead(BATTERY_PIN);
  float voltageAtADC = (float)analogValue * (ADC_MAX_VOLTAGE / ADC_RESOLUTION);
  return (voltageAtADC * (R1 + R2) / R2) * calibration_factor;
}

int getBatteryPercentage(float voltage)
{
  if (voltage >= 4.2)
    return 100;
  if (voltage <= 3.3)
    return 0;
  return (int)((voltage - 3.3) / 0.9 * 100.0);
}

void adjustTimezone(time_t &timestamp)
{
  struct tm timeinfo;
  localtime_r(&timestamp, &timeinfo);
  TimeElements te;
  te.Second = timeinfo.tm_sec;
  te.Minute = timeinfo.tm_min;
  te.Hour = timeinfo.tm_hour;
  te.Wday = timeinfo.tm_wday + 1;
  te.Day = timeinfo.tm_mday;
  te.Month = timeinfo.tm_mon + 1;
  te.Year = timeinfo.tm_year + 1900 - 1970;
  timestamp = makeTime(te);
}

void drawRetroText(int startX, int startY, String text, int scale)
{
  for (int i = 0; i < text.length(); i++)
  {
    char c = text.charAt(i);
    if (c >= 32 && c <= 126)
    {
      int idx = c - 32;
      for (int col = 0; col < 5; col++)
      {
        uint8_t line = font5x7[idx][col];
        for (int row = 0; row < 7; row++)
        {
          if (line & (1 << row))
          {
            display.fillRect(startX + col * scale, startY + row * scale, scale, scale);
          }
        }
      }
    }
    startX += 6 * scale;
  }
}

int getRetroTextWidth(String text, int scale)
{
  return text.length() * 6 * scale;
}

// --- SCREENS ---
void drawClockScreen(time_t datetimenow, float batteryVoltage)
{
  display.clear();
  display.displayOn();

  // Статус у лівому верхньому куті (WAIT, CONN, TIME OK)
  drawRetroText(0, 0, currentBleStatus, 1);

  String batStr = String(getBatteryPercentage(batteryVoltage)) + "%";
  int batWidth = getRetroTextWidth(batStr, 1);
  drawRetroText(128 - batWidth, 0, batStr, 1);

  display.drawHorizontalLine(0, 9, 128);

  // ГОЛОВНИЙ ЧАС
  String timeStr = (hour(datetimenow) < 10 ? "0" : "") + String(hour(datetimenow)) + ":" + (minute(datetimenow) < 10 ? "0" : "") + String(minute(datetimenow));
  int timeWidth = getRetroTextWidth(timeStr, 3);
  drawRetroText(64 - (timeWidth / 2), 18, timeStr, 3);

  display.display();
}

void updateDisplay()
{
  struct timeval tv_now;
  gettimeofday(&tv_now, NULL);
  time_t current_rtc_time = tv_now.tv_sec;

  time_t local_display_time = current_rtc_time;
  adjustTimezone(local_display_time);
  setTime(local_display_time);

  drawClockScreen(local_display_time, rtcData.lastBatteryVoltage);
}

// --- BLE CALLBACKS ---
class ServerCallbacks : public NimBLEServerCallbacks
{
  void onConnect(NimBLEServer *pServer)
  {
    currentBleStatus = "CONN";
    screenNeedsUpdate = true;
    Serial.println("Телефон ПІДКЛЮЧИВСЯ!");
  }
  void onDisconnect(NimBLEServer *pServer)
  {
    if (currentBleStatus != "TIME OK")
    {
      currentBleStatus = "WAIT";
    }
    screenNeedsUpdate = true;
    Serial.println("Телефон ВІД'ЄДНАВСЯ!");
    NimBLEDevice::startAdvertising();
  }
};

class SettingsCallbacks : public NimBLECharacteristicCallbacks
{
  void onWrite(NimBLECharacteristic *pCharacteristic)
  {
    String payload = String(pCharacteristic->getValue().c_str());
    payload.trim();
    Serial.println("ОТРИМАНО КОМАНДУ: " + payload);

    // Якщо телефон надіслав команду часу (наприклад, "TIME:1722862205")
    if (payload.startsWith("TIME:"))
    {
      time_t newTime = payload.substring(5).toInt();
      if (newTime > 0)
      {
        struct timeval tv = {.tv_sec = newTime};
        settimeofday(&tv, NULL);
        setTime(newTime);
        currentBleStatus = "TIME OK";
        Serial.println("Час успішно оновлено!");
      }
    }
    // Старі налаштування залишаємо для сумісності
    else if (payload.startsWith("CONF:"))
    {
      currentBleStatus = "CONF OK";
    }
    screenNeedsUpdate = true;
  }
};

void initBLE()
{
  NimBLEDevice::init("GlucoWatch_ESP");
  NimBLEDevice::setPower(ESP_PWR_LVL_P9);
  NimBLEDevice::setMTU(256);
  NimBLEDevice::setSecurityAuth(false, false, false);

  NimBLEServer *pServer = NimBLEDevice::createServer();
  pServer->setCallbacks(new ServerCallbacks());

  NimBLEService *pService = pServer->createService(SERVICE_UUID);

  // Нам зараз потрібна ТІЛЬКИ характеристика налаштувань
  NimBLECharacteristic *pSetChar = pService->createCharacteristic(SETTINGS_CHAR_UUID, NIMBLE_PROPERTY::WRITE);
  pSetChar->setCallbacks(new SettingsCallbacks());

  pService->start();
  NimBLEAdvertising *pAdvertising = NimBLEDevice::getAdvertising();
  pAdvertising->addServiceUUID(SERVICE_UUID);
  pAdvertising->start();
}

// --- SETUP ---
void setup()
{
  setCpuFrequencyMhz(80);
  WRITE_PERI_REG(RTC_CNTL_BROWN_OUT_REG, 0);
  Serial.begin(115200);

  setenv("TZ", tzInfo, 1);
  tzset();
  rtcData.lastBatteryVoltage = getBatteryVoltage();

  // Встановлюємо дефолтний час (наприклад, 00:00), щоб побачити різницю
  struct timeval tv = {.tv_sec = 1704067200}; // 1 Jan 2024
  settimeofday(&tv, NULL);

  display.init();
  display.flipScreenVertically();
  display.setContrast(100);

  initBLE();
  updateDisplay();
}

// --- LOOP ---
void loop()
{
  if (screenNeedsUpdate)
  {
    updateDisplay();
    screenNeedsUpdate = false;
  }

  // Оновлюємо екран щосекунди, щоб бачити, як іде час
  static unsigned long lastTimeUpdate = 0;
  if (millis() - lastTimeUpdate > 1000)
  {
    updateDisplay();
    lastTimeUpdate = millis();
  }

  delay(50);
}