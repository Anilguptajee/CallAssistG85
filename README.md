# CallAssist G85 (Moto G85 • Native Android + Free AI Backend)

Aapke **Moto G85** ke liye banaya gaya **₹0-friendly Call Assistance Android App** (Kotlin + Jetpack Compose) aur optional **Free Python FastAPI + Gemini API Backend**.

## Folder Structure

- `android-app/` — **Native Android App (Kotlin + Jetpack Compose + Material 3)**
  - **Home Screen:** Assistant ON/OFF, Free Auto-SMS toggle, Quick Modes (Busy / Driving / Unreachable / Sleeping / Custom), Recent Logs.
  - **AI Instructions:** Aapka naam, Hindi / Hinglish / English bhasha, Custom Instruction prompt, Auto-SMS template (`{name}` aur `{link}`).
  - **AI Voice Demo (Simulator):** Android ka built-in free **SpeechRecognizer + TextToSpeech** — bina virtual number ke Hindi/Hinglish me bolkar AI test karein. Optional Gemini Free API key dalne par real Gemini AI chalega!
  - **Jio Forwarding Helper:** Jio Bihar conditional forwarding codes (`*405*`, `*409*`, `*403*`, `*406`, `*410`, `*404`, `*#21#`, `##002#`) seedha Dialer me kholne ke buttons + safety warning.
  - **Inbox & Settings:** Urgent badges, full transcript viewer, optional Gemini API key & future Backend URL.
- `backend/` — **Optional Free FastAPI + Caller Web Link**
  - Caller ko Auto-SMS me `/assist` link bhej sakte hain — caller browser me bolkar ya likhkar aapke AI Assistant se baat karega aur message save ho jayega!
  - Future Exotel / Twilio virtual number webhooks ke liye placeholders ready hain.

---

## Step 1 (Recommended for 4 GB RAM): Cloud APK Build via GitHub Actions (₹0)

Is PC par Android Studio install karne ki zaroorat nahi!

1. **GitHub** (https://github.com) par ek naya **Private** (ya Public) repository banayein (e.g. `CallAssistG85`).
2. `C:\Users\A2Z MEHTA\.gemini\antigravity\scratch\CallAssistG85` folder ki files us repo me push/upload karein (`.github/workflows/build-apk.yml` ke sath).
   ```bash
   cd "C:\Users\A2Z MEHTA\.gemini\antigravity\scratch\CallAssistG85"
   git init
   git add .
   git commit -m "Initial CallAssist G85 app"
   git branch -M main
   git remote add origin https://github.com/<USERNAME>/CallAssistG85.git
   git push -u origin main
   ```
3. GitHub repo me **Actions** tab kholein → **Build Moto G85 APK** run apne aap shuru ho jayega (manual run ke liye **Run workflow** button bhi hai).
4. Build complete hone par (lagbhag 3–5 min), run ke andar **Artifacts → `CallAssistG85-debug-apk`** download karke unzip karein (`app-debug.apk`).
5. **Moto G85** me *USB Debugging* ON karein, USB se PC se jodein, aur APK install karein:
   ```powershell
   C:\adb\adb.exe devices
   C:\adb\adb.exe install -r path\to\app-debug.apk
   ```
   *(Ya `app-debug.apk` ko phone me copy karke sidha tap karke install kar lein.)*

---

## Alternative: Local Android Studio Build (8+ GB RAM recommended)

1. **Android Studio** install karein: https://developer.android.com/studio
2. Android Studio kholkar **Open** → ye folder select karein:
   `C:\Users\A2Z MEHTA\.gemini\antigravity\scratch\CallAssistG85\android-app`
3. Android Studio ko Gradle Sync complete karne dein (pehli baar internet chahiye).
4. Apne **Moto G85** me:
   - *Settings → About phone → Build number* par 7 baar tap karein (Developer options ON).
   - *Settings → System → Developer options → USB debugging* ON karein.
   - USB cable se PC se jodein.
5. Android Studio me upar **Run (▶)** button dabayein — app seedha aapke Moto G85 par install ho jayega!
6. APK file banane ke liye: **Build → Build Bundle(s) / APK(s) → Build APK(s)**.

---

## Step 2: Optional Free AI Backend Chalana (₹0)

```bash
cd backend
python -m venv venv
venv\Scripts\activate
pip install -r requirements.txt
copy .env.example .env
# .env me apna free GEMINI_API_KEY aur OWNER_NAME bharein
uvicorn main:app --host 0.0.0.0 --port 8000
```

Browser me kholein: `http://localhost:8000/assist`
Free cloud deploy ke liye **Render** ya **Cloud Run** free tier par deploy karein aur woh HTTPS link Moto G85 app ke **Rules → Free AI Web Link** box me paste kar dein.

---

## Important Limitations & Safety

- **Phone switch off / out of network** hone par koi bhi on-device Android app call ko phone par receive nahi kar sakta. Real live voice call forwarding ke liye baad me Indian virtual number (Exotel / Plivo / Knowlarity) lena hoga (~₹300–₹1,000+/month).
- **Auto-SMS** aapke Jio recharge ke SMS balance se chalta hai aur same number par cooldown (default 10 min) ke sath chalta hai taaki spam na ho.
- **Security:** Kisi anjaan vyakti ke kehne par kabhi bhi `*401*` ya call forwarding code dial na karein. Apna Gemini API key kisi ke sath share na karein.
