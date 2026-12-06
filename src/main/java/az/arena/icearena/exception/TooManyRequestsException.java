package az.arena.icearena.exception;

/** Həddindən çox cəhd (məs. səhv parolla girişin təkrarı) — HTTP 429 qaytarılır. */
public class TooManyRequestsException extends RuntimeException {

    public TooManyRequestsException(String message) {
        super(message);
    }
}
