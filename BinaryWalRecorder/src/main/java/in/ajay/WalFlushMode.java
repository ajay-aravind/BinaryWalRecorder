package in.ajay;

public enum WalFlushMode {
    EACH_APPEND, //flushes file per append
    MANUAL_FLUSH, //client can flush whenever needed
    ASYNC_AUTO_FLUSH //flushes based on a timer and queue length periodically
}
