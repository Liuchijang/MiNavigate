# Cài quick app (.rpk) lên Band 9

Nghiên cứu ngày 2026-12-20 từ tài liệu chính thức của Xiaomi (gói demo interconnect + iot.mi.com)
và kiểm tra trên Mi Fitness 3.62.0 của máy dev.

## Các đường cài, theo tài liệu chính thức

### 1. Menu Debug ẩn trong Mi Fitness (đường chính thức duy nhất cho máy thật)
FAQ của Xiaomi (`iot.mi.com/vela/quickapp/.../faq.html`, mục "如何将rpk上传到手表真机运行"):

```
小米运动健康 (Mi Fitness) → 我的 (Me) → 关于 (About) → Debug
  → 第三方应用 (Third-Party Apps)
  → Click input package name   (卸载mới cần package đầy đủ; cài thì gõ ký tự bất kỳ)
  → Install third app → chọn file .rpk
  → cài xong có Toast báo
```

**Điều kiện (quan trọng):** menu Debug này **bị khóa**. Tài liệu ghi Mi Fitness cho mục đích này
"目前是通过商务拉群对接的方式提供" — chỉ mở cho tài khoản dev được Xiaomi onboard qua kênh doanh nghiệp
(liên hệ `changjian@xiaomi.com`). Bản Mi Fitness tải từ store thường **không hiện** menu Debug.
Trên máy dev (3.62.0) không thấy activity/fragment cài third-app nào exported trong dumpsys — khớp với
việc menu này ẩn và chỉ bật cho tài khoản được cấp quyền.

Yêu cầu chữ ký (cả bản EN và ZH): "手表和手机通信前会检查应用的签名，签名不正确通信会被拒绝" —
band kiểm tra chữ ký khi giao tiếp; .rpk phải **cùng chữ ký với APK**. Ngoài ra không cần Xiaomi ký riêng.

### 2. AIoT-IDE — chỉ chạy trên simulator
`iot.mi.com/vela/quickapp/.../use-ide.html`: AIoT-IDE chỉ debug/run trên **máy ảo Vela**, không đẩy
`.rpk` xuống band thật. Không dùng được cho mục tiêu test trên thiết bị thật.

### Tài liệu KHÔNG yêu cầu
Không đề cập: tài khoản dev trên band, bật developer mode trên band, firmware CN, hay auth key —
cho **đường chính thức số 1**. (Auth key là của đường cộng đồng bên dưới, không phải của Xiaomi.)

## Đường cộng đồng (thực tế cho cá nhân)

Vì menu Debug bị khóa, cách khả thi cho người dùng lẻ là sideload qua BLE bằng **auth key hợp lệ của
chính band mình** (không bypass gì của Xiaomi — dùng đúng khóa thiết bị của bạn):

- **AstroBox** (abox.run) — Android/Windows, hỗ trợ Band 9. Lấy auth key bằng đăng nhập Xiaomi trong
  AstroBox, hoặc trích `encryptKey` từ log Mi Fitness (Me → About → chạm icon ~10 lần → log trong
  `Download/wearablelog`). Xem `README`/chat.
- **Notify for Xiaomi** (trả phí) — Device → Third party app (.rpk).
- Mỗi lần AstroBox kết nối sẽ ghép đôi lại BLE; cài xong mở Mi Fitness để band kết nối lại.

**Rủi ro firmware:** có báo cáo (chưa tự kiểm chứng) rằng firmware Global của Band 9/10 bị gỡ service
cài app bên thứ ba; chỉ CN cài được. Model band của máy dev: `miwear.watch.n66gl`. Thử AstroBox để biết
chắc band này có nhận .rpk không.

## Khuyến nghị cho dự án
1. Thử **AstroBox** trước — nhanh nhất để biết Band 9 này có nhận .rpk không.
2. Nếu định phát hành cho người dùng thật ở quy mô lớn: cân nhắc **đăng ký dev với Xiaomi**
   (`changjian@xiaomi.com`) để dùng đường cài chính thức, vì bắt người dùng tự sideload AstroBox là rào
   cản lớn. Đây cũng là lý do G Navigation cần được Xiaomi hỗ trợ mới cài thẳng trong app được.

## CẬP NHẬT 2026-12-20 (đính chính): Debug menu bản này CHỈ có pull log

Reversed 2026-12-20: Quan sát thực tế trên Mi Fitness 3.62.0 (Band 9 n66gl) — chạm "About this app"
~6 lần CÓ mở menu Debug ẩn, NHƯNG menu đó **chỉ có chức năng chuyển/pull log, KHÔNG có "Third-Party
Apps / Install third app"**. Tức đường cài .rpk qua Debug menu mà FAQ Xiaomi mô tả **không khả dụng**
trên bản Mi Fitness này. (Log chỉ cho thấy `initThirdAppInstallResult` chạy nền — đó là khởi tạo danh
sách, không phải UI cài.)

G Navigation cài được app band bằng **cơ chế riêng của nó** (install broker `IInstallBridge` /
`vela_direct_install` thấy trong gnavigation-analysis.md), nhiều khả năng do app được Xiaomi
whitelist — không tái tạo được nếu không có whitelist, và không nên RE Mi Fitness để lách (safety).

=> Đường khả thi cho MiNavigate trên máy cá nhân vẫn là **sideload BLE bằng auth key của chính band**:
   AstroBox hoặc Notify. File .rpk đã đẩy sẵn vào `/sdcard/Download/`:
   `com.minavigate.app.release.0.1.0.rpk` và `...debug.0.1.0.rpk` (cùng chữ ký với APK).

**Câu hỏi chặn hiện tại:** G Navigation có THỰC SỰ cài được app lên Band 9 n66gl này và chạy không?
- Nếu CÓ: band này nhận app bên thứ ba → AstroBox sẽ cài được MiNavigate.
- Nếu KHÔNG (chỉ chạy trên điện thoại, band không có app): có thể firmware Global đã chặn, AstroBox
  cũng sẽ không cài được → phải đổi chiến lược (ví dụ chế độ thông báo thường, không cần quick app).
