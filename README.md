# CameraUZ — Remote AI Camera System

CameraUZ is a consent-based phone-to-Mac camera system:
- Android app captures camera frames while a visible foreground-service notification is active.
- FastAPI server pairs Android and the Mac dashboard using a six-digit Room ID.
- YOLOv8 detects the `person` class and draws bounding boxes.
- Mac dashboard displays the processed stream and sends camera/torch commands.

## Important limitations
- This is a LAN-first development starter, not a hardened public-internet surveillance service.
- Android camera foreground services must be started while the app is visible and the user has granted camera permission. Android/OEM policies may stop camera access when locked or under battery pressure. No app can guarantee uninterrupted 24/7 camera operation on every phone.
- Torch support depends on the device and camera. Browser torch control is available only when the browser exposes it; Android torch commands are handled by CameraX.
- Use only on devices and in places where you have permission to record. Keep the notification visible.
- Do not expose port 8000 directly to the internet. For remote use, put the server behind HTTPS/WSS and authentication.

## Requirements
- macOS with Python 3.10+ (3.11 recommended)
- Android Studio (current stable), Android SDK 35, JDK 17
- Android phone on the same Wi-Fi/LAN as the Mac for the initial setup
- Optional: NVIDIA GPU for faster inference; CPU works but may be slower

## 1. Start the Python server (Mac)
```bash
cd CameraUZ/server
python3 -m venv .venv
source .venv/bin/activate
python -m pip install --upgrade pip
pip install -r requirements.txt
python main.py
```
The first run downloads YOLOv8n weights (`yolov8n.pt`) from Ultralytics if not present.
Open `http://127.0.0.1:8000` on the Mac.

The terminal prints a six-digit Room ID. Enter it in the Android app. The dashboard also displays the code.

## 2. Connect Android
1. Open `CameraUZ/android` in Android Studio.
2. Let Gradle sync and install the app on your phone.
3. Ensure the phone and Mac are on the same Wi-Fi.
4. Find the Mac's LAN IP address (System Settings → Wi-Fi → Details, or `ipconfig getifaddr en0`).
5. In the app, enter `ws://MAC_LAN_IP:8000/ws/phone/ROOM_ID`.
6. Grant camera permission and tap **Connect**. Keep the persistent notification visible.
7. On the Mac dashboard, enter the same Room ID and tap **Connect**.

For local emulator testing, use `10.0.2.2` instead of `127.0.0.1` to reach the host machine. A physical phone must use the Mac's LAN IP.

## 3. Dashboard controls
- Switch Camera: switches the browser camera when the Mac itself is the video source. For an Android source, use the dashboard command to switch the phone camera.
- Torch: sends a torch command to Android. The browser source also attempts browser torch control where supported.
- Night Vision: server-side CLAHE enhancement.
- HD / Full HD: changes the requested browser capture size. Actual phone camera resolution depends on CameraX/device support and network throughput.

## Network / firewall
Allow incoming TCP connections to port 8000 on the Mac. The Android app uses cleartext `ws://` for LAN development. For use outside a trusted LAN, configure HTTPS/WSS and authentication before deployment.

## Project structure
```text
CameraUZ/
├── README.md
├── server/
│   ├── main.py
│   ├── requirements.txt
│   └── static/
│       ├── index.html
│       ├── app.js
│       └── style.css
└── android/
    ├── settings.gradle.kts
    ├── build.gradle.kts
    ├── gradle.properties
    └── app/
        ├── build.gradle.kts
        └── src/main/
            ├── AndroidManifest.xml
            ├── java/com/camerauz/agent/
            │   ├── MainActivity.kt
            │   └── CameraService.kt
            └── res/values/strings.xml
```
