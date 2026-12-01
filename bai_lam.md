# Bài làm CinemaBox – Database + Backend

Họ tên: Tô Anh Tuấn
Mã sinh viên: 100984
Lớp: HN-KS24-CNTT2

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [x] Endpoint GET /api/rooms/{id}
- [ ] F1  - [ ] F2  - [ ] F3  - [ ] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

- Trước mốc 1 đã hoàn thiện và push I1, I2, I3 (SQL tầng Intern) và endpoint `GET /api/rooms/{id}` (BE tầng Intern), đồng thời bắt đầu viết nháp `f1_employees.sql`.
- Trong Pha 2 (mức AI-2) đã hoàn thiện nốt F1–F3, API khách hàng (4.2.4), toàn bộ phần đặt vé an toàn (4.3.1–4.3.3) và toàn bộ phần nâng cao (4.3.4a–d).

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

- **Cách chọn:** Sử dụng khoá bi quan cấp dòng (Pessimistic Write Lock) bằng `@Lock(LockModeType.PESSIMISTIC_WRITE)` trên phương thức `ShowtimeRepository.findByIdForUpdate(Long id)` (sinh câu lệnh `SELECT ... FOR UPDATE`) bên trong transaction `@Transactional` của `BookingService.create(...)`. Đồng thời bổ sung ràng buộc tầng cơ sở dữ liệu `CONSTRAINT ck_showtimes_available_seats CHECK (available_seats >= 0)` trong `schema.sql` làm chốt chặn cuối cùng.
- **Vì sao chọn cách này:** Khi nhiều request đặt vé cùng lúc vào **cùng một suất chiếu**, khoá `FOR UPDATE` buộc các transaction xử lý tuần tự trên dòng `showtimes` đó nên không bao giờ xảy ra race condition dẫn đến bán vượt ghế. Các request vào **hai suất chiếu khác nhau** khoá hai dòng khác nhau nên vẫn chạy song song bình thường. Đặc biệt, khi có request bị thanh toán lỗi rồi rollback, request đang chờ khoá sẽ thấy lại đúng số ghế còn trống và đặt thành công thay vì bị từ chối nhầm `409 NOT_ENOUGH_SEATS`.
- **Cách kiểm chứng:** Đã viết và chạy xanh test đa luồng `BookingApiTest.datVeDongThoiKhongBanVuotGhe` (10 luồng tranh 5 ghế) và `BookingApiTest.datVeDongThoiLanThanhToanLoi` (8 luồng trộn lẫn đặt hợp lệ và thanh toán vượt hạn mức 1.000.000đ) bằng lệnh `.\gradlew.bat test`.

### Cách bạn hoàn tác khi thanh toán lỗi

- Toàn bộ luồng đặt vé trong `BookingService.create(...)` được đặt trong một `@Transactional`.
- Sau khi kiểm tra tồn tại khách hàng, khoá suất chiếu và kiểm tra đủ ghế, service trừ `available_seats` rồi gọi `showtimeRepository.saveAndFlush(showtime)`, sau đó mới gọi `paymentGateway.charge(customerId, totalAmount)`.
- Khi cổng thanh toán từ chối, `FakePaymentGateway` ném `PaymentFailedException` (là unchecked `RuntimeException`). Spring Transaction tự động rollback toàn bộ transaction: `available_seats` trở về đúng giá trị ban đầu và không có dòng `bookings` trạng thái `CONFIRMED` nào được ghi xuống CSDL.
- `GlobalExceptionHandler` bắt `PaymentFailedException` và trả về HTTP `402` với mã lỗi `PAYMENT_FAILED` theo đúng cấu trúc `ApiError`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

1. Lớp `BookingApiTest` (`src/test/java/vn/rikkei/cinemabox/BookingApiTest.java`):
   - `datVeThanhCongVaGiamGiaGold`: Kiểm tra đặt vé hợp lệ trả về `201`, trạng thái `CONFIRMED`, có `paymentRef`, trừ đúng `available_seats`, tính đúng tiền cho khách `STANDARD` và giảm 20% làm tròn xuống tới đồng cho khách `GOLD`.
   - `datVeThanhToanBiTuChoiHoanTacDuLieu`: Kiểm tra khi tổng tiền > 1.000.000đ thì cổng thanh toán từ chối, API trả về `402 PAYMENT_FAILED`, đồng thời `available_seats` và tổng số vé `CONFIRMED` trong CSDL không thay đổi (chứng minh rollback thành công).
   - `datVeKhongDuGheVaDuLieuSai`: Kiểm tra validate `quantity` ngoài `[1..6]` trả `400 VALIDATION_FAILED`, khách không tồn tại trả `404 NOT_FOUND`, không đủ ghế trả `409 NOT_ENOUGH_SEATS` và không làm thay đổi dữ liệu.
   - `huyVeThanhCongVaTrangThaiKhongHopLe`: Kiểm tra `POST /api/bookings/{id}/cancel` huỷ vé `CONFIRMED` thành `CANCELLED` và cộng trả lại ghế (`200`), huỷ lại vé đã `CANCELLED` trả `409 INVALID_STATE`, huỷ vé không tồn tại trả `404 NOT_FOUND`.
   - `rangBuocCoSoDuLieuChanSoGheAm`: Kiểm tra chạy trực tiếp câu SQL `UPDATE showtimes SET available_seats = -1` bị H2 chặn bằng `DataIntegrityViolationException` nhờ ràng buộc `CHECK (available_seats >= 0)`.
   - `datVeDongThoiKhongBanVuotGhe`: Cho 10 luồng đồng thời đặt vào một suất chiếu còn 5 ghế; kiểm chứng đúng 5 request nhận `201`, 5 request nhận `409`, `available_seats = 0` và `ghế ban đầu = ghế còn lại + tổng vé CONFIRMED`.
   - `datVeDongThoiLanThanhToanLoi`: Cho 8 luồng đồng thời (3 luồng đặt 5 vé gây lỗi thanh toán `402`, 5 luồng đặt 2 vé hợp lệ) vào suất chiếu còn 6 ghế; kiểm chứng bán đủ 6 ghế cho 3 luồng hợp lệ (không từ chối nhầm), `available_seats = 0`, mọi vé `CONFIRMED` đều có `payment_ref` và không có mã lỗi 500.

2. Lớp `CustomerAndSqlTest` (`src/test/java/vn/rikkei/cinemabox/CustomerAndSqlTest.java`):
   - `customerApiDayDuTinhNangVaLoi`: Kiểm tra tạo khách hàng (trim `fullName`, mặc định `STANDARD`), trùng email (`409 CONFLICT`), sai validation gồm `fullName` < 2 ký tự sau trim và `memberLevel` lạ (`400 VALIDATION_FAILED`), JSON hỏng (`400 BAD_REQUEST`), xem chi tiết (`200`/`404`), phân trang mặc định, vượt trang (`200` content rỗng) và tham số phân trang sai (`400 BAD_REQUEST`).
   - `kiemTraSqlFresherF1F2F3`: Thực thi trực tiếp `f1_employees.sql`, `f2_ve_theo_the_loai.sql`, `f3_khach_mua_nhieu.sql` trên H2 để kiểm chứng tạo bảng + các ràng buộc (`UNIQUE`, `CHECK`, `FOREIGN KEY`, `DEFAULT CURRENT_DATE`), tên cột kết quả và điều kiện lọc/gom nhóm.
   - `kiemTraSqlInternI1I2I3`: Thực thi trực tiếp `i1_phim_thang_11.sql`, `i2_suat_buoi_toi.sql`, `i3_ve_khach_gold.sql` trên H2 để kiểm chứng cú pháp, tên cột và kết quả truy vấn.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
| --- | --- | --- | --- |
| 1 | Kiểm tra và hoàn thiện 3 tệp SQL tầng Fresher (`f1_employees.sql`, `f2_ve_theo_the_loai.sql`, `f3_khach_mua_nhieu.sql`) theo yêu cầu đề bài. | Phát hiện `f1_employees.sql` viết nháp đang để `email VARCHAR(50)` (thiếu so với yêu cầu tối đa 150 ký tự) và thiếu dấu `;`; gợi ý sửa `VARCHAR(150)`, dùng `LEFT JOIN` + `COUNT(DISTINCT m.id)` + `COALESCE(SUM(b.quantity), 0)` cho F2 và `GROUP BY ... HAVING SUM(b.quantity) >= 6` cho F3. | **Giữ và sửa theo gợi ý:** Sửa `VARCHAR(150)` cho F1 và áp dụng truy vấn F2, F3 vì `COUNT(DISTINCT m.id)` tránh đếm trùng phim khi join nhiều suất chiếu/vé. Đã kiểm chứng trực tiếp bằng test `CustomerAndSqlTest.kiemTraSqlFresherF1F2F3` chạy trên H2 chế độ MySQL. |
| 2 | Xây dựng API khách hàng (4.2.4) và xử lý lỗi tập trung đúng bảng mã lỗi `ApiError`. | Gợi ý tạo `CreateCustomerRequest` có compact constructor tự `trim()` trường `fullName` trước khi Bean Validation chạy, validate `memberLevel` bằng `@Pattern("^(STANDARD | GOLD)$")`, và bổ sung các`@ExceptionHandler` trong `GlobalExceptionHandler` cho `MethodArgumentNotValidException`,`HttpMessageNotReadableException`,`MethodArgumentTypeMismatchException`,`DataIntegrityViolationException`, v.v. | **Giữ phần lớn, kiểm tra kỹ edge case:** Không tự chuyển `phone` rỗng thành `null` để chuỗi rỗng vẫn bị chặn đúng bởi `@Pattern`; chỉ trim `fullName` đúng yêu cầu đề. Đã kiểm chứng toàn bộ case `201/200/400/404/409` bằng `CustomerAndSqlTest.customerApiDayDuTinhNangVaLoi`. |
| 3 | Thiết kế cơ chế đặt vé an toàn khi nhiều người đặt cùng lúc, hoàn tác khi thanh toán lỗi, và phần nâng cao (huỷ vé, ràng buộc DB, test đồng thời). | So sánh 2 phương án: (1) trừ ghế bằng câu UPDATE rồi hoàn lại thủ công nếu thanh toán lỗi vs (2) dùng khoá bi quan `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) trong `@Transactional` + ràng buộc `CHECK (available_seats >= 0)` trong `schema.sql`. Đề xuất chọn phương án (2) và khoá `Booking` trước `Showtime` khi huỷ vé. | **Giữ phương án (2), loại bỏ phương án (1):** Phương án (1) dễ gây từ chối nhầm `409 NOT_ENOUGH_SEATS` trong lúc một request khác đang chờ thanh toán 80ms rồi thất bại; phương án (2) đảm bảo vừa không bán vượt ghế vừa không từ chối nhầm, đồng thời rollback nguyên tử khi có `PaymentFailedException`. Đã kiểm chứng bằng `.\gradlew.bat test` (7 test trong `BookingApiTest` + 2 test `TuKiemTraTest` + 3 test `CustomerAndSqlTest` đều xanh) và `.\gradlew.bat bootJar` build thành công. |
| 4 | Nhờ AI rà soát lại các tệp SQL Intern (`i1`, `i2`, `i3`) đã viết ở Pha 1 trước khi chốt mốc 2. | Phát hiện `i1_phim_thang_11.sql` dùng ngoặc kép `"2026-11-01"` (lỗi trên H2), sắp xếp sai `title desc` (đề yêu cầu `ASC`), thiếu dấu `;`; phát hiện `i3_ve_khach_gold.sql` gõ nhầm tên cột `c.membership_level` thay vì `c.member_level`. | **Giữ và sửa theo gợi ý:** Sửa nháy đơn `'...'`, `title ASC;` ở I1 và `c.member_level` ở I3. Đã kiểm chứng bằng cách chạy trực tiếp cả 3 tệp SQL trên H2 trong test `CustomerAndSqlTest.kiemTraSqlInternI1I2I3` (`.\gradlew.bat test` xanh 100%). |
