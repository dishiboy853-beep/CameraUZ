import asyncio
import base64
import os
import random
import threading
from pathlib import Path
from typing import Dict, Optional

import cv2
import numpy as np
from fastapi import FastAPI, WebSocket, WebSocketDisconnect
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles
from ultralytics import YOLO

BASE = Path(__file__).resolve().parent
STATIC = BASE / "static"
MODEL_NAME = os.getenv("YOLO_MODEL", "yolov8n.pt")
CONFIDENCE = float(os.getenv("YOLO_CONFIDENCE", "0.35"))

app = FastAPI(title="CameraUZ Remote AI Camera")
app.mount("/static", StaticFiles(directory=str(STATIC)), name="static")

# A single active room is intentionally used for this starter project.
ROOM_ID = f"{random.randint(0, 999999):06d}"
phone_socket: Optional[WebSocket] = None
dashboard_sockets: set[WebSocket] = set()
night_vision = False
model = None
model_lock = threading.Lock()


def get_model():
    global model
    if model is None:
        with model_lock:
            if model is None:
                model = YOLO(MODEL_NAME)
    return model


@app.get("/")
async def home():
    return FileResponse(STATIC / "index.html")


@app.get("/api/status")
async def status():
    return {"room_id": ROOM_ID, "phone_connected": phone_socket is not None,
            "dashboard_connected": len(dashboard_sockets) > 0}


async def broadcast(payload: dict):
    stale = []
    for ws in list(dashboard_sockets):
        try:
            await ws.send_json(payload)
        except Exception:
            stale.append(ws)
    for ws in stale:
        dashboard_sockets.discard(ws)


def analyze_frame(frame: np.ndarray) -> np.ndarray:
    """Run person detection and optionally enhance low-light imagery."""
    h, w = frame.shape[:2]
    if night_vision:
        lab = cv2.cvtColor(frame, cv2.COLOR_BGR2LAB)
        l, a, b = cv2.split(lab)
        clahe = cv2.createCLAHE(clipLimit=2.5, tileGridSize=(8, 8))
        l = clahe.apply(l)
        frame = cv2.cvtColor(cv2.merge((l, a, b)), cv2.COLOR_LAB2BGR)

    try:
        results = get_model().predict(frame, conf=CONFIDENCE, classes=[0], verbose=False)
        for result in results:
            for box in result.boxes:
                x1, y1, x2, y2 = map(int, box.xyxy[0].tolist())
                conf = float(box.conf[0])
                # Green = high confidence, red = lower confidence.
                color = (0, 210, 0) if conf >= 0.65 else (0, 0, 255)
                cv2.rectangle(frame, (x1, y1), (x2, y2), color, 2)
                label = f"PERSON {conf * 100:.1f}%"
                cv2.rectangle(frame, (x1, max(0, y1 - 26)), (x1 + 155, y1), color, -1)
                cv2.putText(frame, label, (x1 + 5, max(17, y1 - 8)),
                            cv2.FONT_HERSHEY_SIMPLEX, 0.52, (255, 255, 255), 1, cv2.LINE_AA)
    except Exception as exc:
        cv2.putText(frame, f"AI unavailable: {str(exc)[:60]}", (12, 28),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.5, (0, 0, 255), 1, cv2.LINE_AA)
    return frame


@app.websocket("/ws/phone/{room_id}")
async def phone_ws(ws: WebSocket, room_id: str):
    global phone_socket
    await ws.accept()
    if room_id != ROOM_ID:
        await ws.send_json({"type": "error", "message": "Invalid Room ID"})
        await ws.close()
        return
    phone_socket = ws
    await broadcast({"type": "phone_status", "connected": True})
    try:
        while True:
            message = await ws.receive_json()
            if message.get("type") == "frame":
                encoded = message.get("data", "")
                try:
                    raw = base64.b64decode(encoded)
                    arr = np.frombuffer(raw, dtype=np.uint8)
                    frame = cv2.imdecode(arr, cv2.IMREAD_COLOR)
                    if frame is None:
                        continue
                    processed = analyze_frame(frame)
                    ok, jpg = cv2.imencode(".jpg", processed, [cv2.IMWRITE_JPEG_QUALITY, 82])
                    if ok:
                        data = base64.b64encode(jpg.tobytes()).decode("ascii")
                        await broadcast({"type": "frame", "data": data})
                except Exception as exc:
                    await broadcast({"type": "server_error", "message": str(exc)[:200]})
            elif message.get("type") == "status":
                await broadcast(message)
    except WebSocketDisconnect:
        pass
    finally:
        if phone_socket is ws:
            phone_socket = None
        await broadcast({"type": "phone_status", "connected": False})


@app.websocket("/ws/dashboard/{room_id}")
async def dashboard_ws(ws: WebSocket, room_id: str):
    global night_vision
    await ws.accept()
    if room_id != ROOM_ID:
        await ws.send_json({"type": "error", "message": "Invalid Room ID"})
        await ws.close()
        return
    dashboard_sockets.add(ws)
    await ws.send_json({"type": "hello", "room_id": ROOM_ID,
                        "phone_connected": phone_socket is not None})
    try:
        while True:
            message = await ws.receive_json()
            kind = message.get("type")
            if kind == "night_vision":
                night_vision = bool(message.get("enabled"))
                await ws.send_json({"type": "night_vision", "enabled": night_vision})
            elif kind in ("switch_camera", "torch"):
                if phone_socket is not None:
                    await phone_socket.send_json(message)
                else:
                    await ws.send_json({"type": "notice", "message": "Android telefon ulanmagan."})
    except WebSocketDisconnect:
        pass
    finally:
        dashboard_sockets.discard(ws)


if __name__ == "__main__":
    import uvicorn
    print(f"\nCameraUZ Room ID: {ROOM_ID}\nDashboard: http://127.0.0.1:8000\n")
    uvicorn.run(app, host="0.0.0.0", port=8000, log_level="info")
