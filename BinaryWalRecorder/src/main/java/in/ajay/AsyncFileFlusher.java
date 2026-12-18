package in.ajay;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;


public class AsyncFileFlusher implements AutoCloseable {

    private final int maxQueueLength =
            AppConfig.getInt("maxQueueLength");

    private final long maxFlushIntervalNanos =
            TimeUnit.MILLISECONDS.toNanos(
                    AppConfig.getInt("maxFlushIntervalInMilliSeconds")
            );

    private final Object monitor = new Object();

    private final WriteAheadLog walLog;

    private int queueLength;
    private boolean closed;

    private final Thread worker;

    public AsyncFileFlusher(WriteAheadLog walLog) {
        this.walLog = walLog;

        worker = new Thread(
                this::runFlusher,
                "wal-background-flusher"
        );

        worker.setDaemon(true);
        worker.start();
    }

    void incrementQueueLength() {
        synchronized (monitor) {
            if (closed) {
                throw new IllegalStateException(
                        "Flusher is closed"
                );
            }

            queueLength++;
            monitor.notifyAll();
        }
    }

    private void runFlusher() {
        while (true) {
            synchronized (monitor) {

                // if there is nothing in the queue wait for notify from increment method
                while (!closed && queueLength == 0) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }

                if (closed && queueLength == 0) {
                    return;
                }

                // take the first record added time as start time
                long startTime = System.nanoTime();

                // wait for queue length to exceed maxQueueLength
                while (!closed
                        && queueLength < maxQueueLength) {

                    long elapsed =
                            System.nanoTime() - startTime;

                    long remaining =
                            maxFlushIntervalNanos - elapsed;

                    if (remaining <= 0) {
                        break;
                    }

                    // wait for max of "remaining" time on the monitor
                        // if we get notify again  from increment method we repeat the loop and break it if queuelength exceeds
                        // if we don't get notify and remaining time is reached then automatically we will get notify and break if remaining is zero
                    try {
                        TimeUnit.NANOSECONDS.timedWait(
                                monitor,
                                remaining
                        );
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }

                // Capture pending count for this batch.
                queueLength = 0;
            }

            try {
                walLog.flush();
            } catch (IOException e) {
                // In production, record the failure and
                // notify callers waiting for durability.
                return;
            }
        }
    }

    @Override
    public void close() throws InterruptedException {
        synchronized (monitor) {
            closed = true;
            monitor.notifyAll();
        }

        worker.join();
    }
}

