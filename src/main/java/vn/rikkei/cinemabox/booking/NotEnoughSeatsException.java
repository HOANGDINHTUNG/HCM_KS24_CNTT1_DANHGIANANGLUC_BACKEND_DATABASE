package vn.rikkei.cinemabox.booking;

public class NotEnoughSeatsException extends RuntimeException {

    public NotEnoughSeatsException() {
        super("Suất chiếu không còn đủ ghế");
    }
}
