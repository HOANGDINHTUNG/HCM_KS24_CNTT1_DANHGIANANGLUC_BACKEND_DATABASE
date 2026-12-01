package vn.rikkei.cinemabox.booking;

public class InvalidBookingStateException extends RuntimeException {

    public InvalidBookingStateException() {
        super("Chỉ có thể huỷ vé đang ở trạng thái CONFIRMED");
    }
}
