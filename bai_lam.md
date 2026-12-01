# Bài làm CinemaBox – Database + Backend

Họ tên: Hoàng Đình Tùng
Mã sinh viên: N24DTCN125
Lớp: HCM-KS24-CNTT1

## Pha 1 (ôn tập có hỗ trợ AI)

Các mục đã hoàn thành trong bản ôn tập có hỗ trợ AI:

- [x] I1 - [x] I2 - [x] I3 - [x] Endpoint GET /api/bookings/{id}
- [x] F1 - [x] F2 - [x] F3 - [x] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

- [x] 4.3.1 API đặt vé, giảm giá GOLD và xử lý lỗi.
- [x] 4.3.2 Giữ đúng số ghế khi nhiều yêu cầu đồng thời.
- [x] 4.3.3 Test tự động, có trường hợp thanh toán lỗi và hoàn tác.
- [x] 4.3.4 Huỷ vé, CHECK số ghế không âm, test đồng thời và thanh toán lỗi xen kẽ.
- [x] 4.3.5 Giải thích cách làm, danh sách test và nhật ký AI.

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Dùng `PESSIMISTIC_WRITE` khi đọc suất chiếu trong transaction, giữ khoá đến khi commit hoặc rollback để các yêu cầu cùng suất không lấy trùng số ghế.
Kiểm tra ghế, trừ ghế, thanh toán và lưu vé đều nằm trong `BookingService.create`; các suất khác nhau được khoá theo từng dòng riêng.
Luồng đặt và huỷ đều khoá suất chiếu trước; huỷ còn khoá dòng vé trước khi kiểm tra trạng thái để không trả ghế hai lần.
Cơ sở dữ liệu có `CHECK (available_seats >= 0)`, thời gian chờ khoá H2 được đặt là 60 giây.
Đã kiểm chứng bằng test 200 yêu cầu cùng đặt 40 ghế: đúng 40 lần trả 201, 160 lần trả 409, không có ghế âm; các test hai suất chiếu, thanh toán lỗi xen kẽ và đặt/huỷ đồng thời cũng đạt.

### Cách bạn hoàn tác khi thanh toán lỗi

`create` trừ ghế và `flush` trước khi gọi `PaymentGateway.charge`, nhưng chưa commit transaction.
`PaymentFailedException` là runtime exception, được truyền ra khỏi service nên Spring rollback cả thay đổi số ghế đã flush; chưa có vé nào của lần đặt lỗi được lưu.
Handler trả 402 với `PAYMENT_FAILED`, còn transaction và khoá đã được giải phóng.

Test dùng giá 250.000 đồng, đặt 5 vé với khách STANDARD: thanh toán 1.250.000 đồng bị từ chối, số ghế vẫn là 20 và không có booking mới.
Ngay sau đó đặt 4 vé thành công, số ghế còn 16.
Trường hợp đồng thời trên 32 ghế gồm 10 lượt đặt 1 vé và 8 lượt đặt 5 vé bị từ chối cho kết quả còn 22 ghế, đúng 10 booking CONFIRMED và tất cả có payment_ref.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

Lớp `BookingApiTest` có 43 lượt kiểm tra, gồm các trường hợp tham số hoá. Test chạy qua MockMvc và cơ sở dữ liệu H2 thật, dùng nguyên `FakePaymentGateway` của bộ khung; không có transaction bao ngoài test để che lỗi commit/rollback giữa các luồng.

| Test | Nội dung kiểm tra |
| --- | --- |
| `standardBookingPersistsPaymentAndDeductsSeats` | Trả 201 đúng 8 trường, lưu đúng tiền và mã thanh toán, trừ ghế và đọc lại được vé. |
| `goldDiscountRoundsDown` | GOLD giảm 15%, làm tròn xuống; có trường hợp 100.001 × 3 thành 255.002 đồng. |
| `gatewayReceivesDiscountedAmount` | Số tiền chuyển cho cổng thanh toán đã được giảm giá GOLD. |
| `gatewayAcceptsExactlyItsLimit` | Thanh toán đúng 1.000.000 đồng vẫn thành công. |
| `paymentFailureRollsBackFlushedSeatsAndLeavesNoBooking` | Thanh toán lỗi trả 402, hoàn tác ghế đã flush, không còn booking của lần lỗi và có thể đặt tiếp. |
| `insufficientSeatsDoNotChangeDataOrReachPayment` | Thiếu ghế trả 409 NOT_ENOUGH_SEATS, không ghi dữ liệu; ưu tiên kiểm tra ghế trước thanh toán. |
| `exactlyRemainingSeatsCanBeBooked` | Đặt đúng số ghế còn lại thành công; yêu cầu tiếp theo bị từ chối. |
| `invalidFieldsDoNotCreateBookings` | Các trường null và quantity ngoài 1–8 trả 400 VALIDATION_FAILED, nêu đúng trường sai. |
| `requiredFieldsCannotBeOmitted` | Thiếu từng trường bắt buộc không tạo booking hoặc thay đổi ghế. |
| `unknownRecordsReturnNotFoundWithoutChanges` | Khách hoặc suất chiếu không tồn tại trả 404, dữ liệu giữ nguyên. |
| `malformedInputReturnsBadRequest` | JSON hỏng, sai kiểu, số thực hoặc số vượt kiểu Integer trả 400 BAD_REQUEST. |
| `databaseRejectsNegativeSeats` | SQL trực tiếp đặt số ghế âm bị CHECK của cơ sở dữ liệu chặn. |
| `cancellationRestoresSeatsOnlyOnce` | Huỷ vé trả 200, giữ thông tin vé, đổi CANCELLED, trả ghế; huỷ lại trả INVALID_STATE. |
| `cancellingUnknownBookingReturnsNotFound` | Huỷ vé không tồn tại trả 404 đúng mẫu. |
| `cancellingInvalidIdReturnsBadRequest` | Mã vé sai kiểu hoặc vượt Long trả 400. |
| `concurrentBookingsSellExactlyAvailableSeats` | 24 yêu cầu đặt 12 ghế cho đúng 12 lần thành công. |
| `twoHundredConcurrentRequestsCannotOversell` | 200 yêu cầu đặt 40 ghế cho đúng 40 lần thành công và không bán vượt. |
| `concurrentBookingsForTwoShowtimesKeepSeparateTotals` | Nhiều yêu cầu vào hai suất giữ đúng số ghế và số vé của từng suất. |
| `concurrentPaymentFailuresRollbackWhileValidRequestsStillSucceed` | Yêu cầu thanh toán lỗi trả 402 trong khi các yêu cầu còn đủ ghế vẫn thành công. |
| `mixedPaymentFailuresAndExhaustedSeatsPreserveInvariant` | Xen kẽ thanh toán lỗi và hết ghế vẫn bán đủ số ghế, trả đúng nhóm lỗi và không mất ghế. |
| `concurrentCancellationsReturnSeatsOnce` | 12 yêu cầu huỷ cùng vé chỉ có một lần thành công, không trả ghế trùng. |
| `cancellationAndNewBookingsCanRunTogether` | Huỷ và đặt đồng thời vẫn giữ đúng tổng ghế và số vé CONFIRMED. |

Chạy `.\gradlew.bat test bootJar`: 119/119 test đạt, build JAR thành công. Ngoài 43 lượt của P2, các bộ `BookingDetailApiTest` (12), `CustomerApiTest` (49), `FresherSqlTest` (6), `InternSqlTest` (7) và `TuKiemTraTest` (2) vẫn đạt.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
| --- | --- | --- | --- |
| 1 | Hoàn thiện P2, chống bán vượt số ghế. | Khoá ghi dòng suất chiếu và xử lý trong một transaction. | Giữ; test 200 yêu cầu trên 40 ghế cho đúng 40 lần thành công, còn 0 ghế và không có vé CONFIRMED thiếu payment_ref. |
| 2 | Hoàn thiện huỷ vé và xử lý khi đặt/huỷ cùng lúc. | Khoá dữ liệu trước khi kiểm tra trạng thái và trả ghế. | Sửa thứ tự để cả hai luồng đều khoá suất chiếu trước, sau đó luồng huỷ khoá vé; test huỷ trùng và đặt/huỷ đồng thời đều đạt. |
| 3 | Tính giảm 15% cho GOLD theo yêu cầu đề. | Dùng BigDecimal và RoundingMode.FLOOR thay cho tính tiền bằng double. | Giữ; các ca làm tròn đều đạt, gồm 100.001 × 3 × 85% thành 255.002 đồng; cổng thanh toán nhận tiền sau giảm. |
| 4 | Kiểm chứng hoàn tác khi thanh toán bị từ chối. | Trừ ghế, flush rồi gọi cổng thanh toán trong cùng transaction; để exception truyền ra ngoài. | Giữ; test thanh toán 1.250.000 đồng trả 402, ghế vẫn 20 và không có booking mới; các ca thanh toán lỗi xen kẽ cũng giữ đúng dữ liệu. |
| 5 | Xem xét các cách đồng bộ và thử lại giao dịch. | Cân nhắc optimistic locking/retry hoặc khoá trong bộ nhớ. | Loại cách tự retry quanh thanh toán vì PaymentGateway không có cơ chế idempotency; không dùng khoá JVM toàn cục vì không bảo vệ được nhiều tiến trình và sẽ chặn cả suất khác. Chọn khoá dòng tại cơ sở dữ liệu. |
| 6 | Rà soát đầu vào đặt vé và lỗi HTTP. | Bean Validation cho trường bắt buộc, quantity 1–8; không cho Jackson ép số thực thành số nguyên. | Giữ và bổ sung cấu hình accept-float-as-int=false; test JSON hỏng, quantity=1.5 và các kiểu sai đều trả 400, không trả 500. |
