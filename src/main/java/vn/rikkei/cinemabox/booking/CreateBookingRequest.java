package vn.rikkei.cinemabox.booking;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record CreateBookingRequest(
        @NotNull(message = "Mã khách hàng không được để trống") Long customerId,
        @NotNull(message = "Mã suất chiếu không được để trống") Long showtimeId,
        @NotNull(message = "Số vé không được để trống")
        @Min(value = 1, message = "Số vé tối thiểu là 1")
        @Max(value = 8, message = "Số vé tối đa là 8") Integer quantity) {
}
