# OfflineTTS (Sherpa-ONNX) — เวอร์ชันเต็ม

แอป Android พากย์เสียงออฟไลน์ 100% (Kotlin + Gradle) ออกแบบให้จัดการไฟล์ผ่าน Termux และ Build APK บน GitHub Actions เท่านั้น

## ความสามารถที่ใส่ไว้แล้ว
- ปุ่มเลือกไฟล์ `.onnx` และ `tokens.txt` จากในเครื่อง (คัดลอกเข้า `filesDir/tts_model/` อัตโนมัติ ไม่ติดปัญหาสิทธิ์ Android 11+)
- โหลดโมเดล Sherpa-ONNX (`OfflineTts`, `OfflineTtsVitsModelConfig`, `assetManager = null`)
- แถบปรับความเร็วเสียงพากย์ (`0.6x` – `1.8x`)
- ปุ่มสร้างและเล่นเสียง (`AudioTrack`) + ปุ่มหยุดเสียง
- ปุ่มบันทึกไฟล์ `.wav` ลงโฟลเดอร์ `Downloads` ผ่าน `MediaStore`
- แจ้งเตือนหากข้อความมีเลข `3, 5, 6, 7, 8, 9` (ข้อจำกัดของโมเดล MMS-TTS ภาษาไทย)

## วิธี Build บน GitHub Actions จาก Termux
```bash
unzip OfflineTTS.zip
cd OfflineTTS
git init
git add .
git commit -m "OfflineTTS full Sherpa-ONNX integration"
git branch -M main
git remote add origin https://github.com/YOUR_USERNAME/OfflineTTS.git
git push -u origin main
```

## ข้อควรตรวจสอบก่อนใช้งานจริง
- ตรวจสอบลิงก์และชื่อไฟล์ `sherpa-onnx-*.aar` ใน `.github/workflows/build.yml` ให้ตรงกับหน้า Releases ล่าสุดของ `k2-fsa/sherpa-onnx`
- โมเดล `.onnx` ที่โหลดจาก `tranhuyluyen/piper-voices-thai` ต้องผ่านสคริปต์ `prepare_sherpa_thai.py` เพื่อสร้าง `tokens.txt` และฝัง metadata ก่อนนำเข้ามาใช้ในแอป
