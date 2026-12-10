package com.inpartnerhub.diligence.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import com.inpartnerhub.diligence.ingestion.ScanException;

class ClamAvScannerTest {

    @Test
    void prematureEofBeforeNulIsTransientFailure() throws Exception {
        try (var server = new ServerSocket(0)) {
            var accepted = CompletableFuture.runAsync(() -> {
                try (var socket = server.accept()) {
                    var in = socket.getInputStream();
                    in.readNBytes(10); // zINSTREAM\0
                    var length = ByteBuffer.wrap(in.readNBytes(4)).getInt();
                    in.readNBytes(length);
                    in.readNBytes(4); // zero-length terminator
                    // Close without sending a NUL-terminated reply
                } catch (IOException ex) {
                    throw new IllegalStateException(ex);
                }
            });
            var scanner = new ClamAvScanner(
                    new IngestionProperties(null, null, "127.0.0.1", server.getLocalPort(), null, null));

            assertThatThrownBy(() -> scanner.scan(new ByteArrayInputStream("data".getBytes(StandardCharsets.US_ASCII))))
                    .isInstanceOf(ScanException.class)
                    .hasMessageContaining("ClamAV closed connection before replying")
                    .matches(ex -> ((ScanException) ex).isTransientFailure());
            accepted.get();
        }
    }

    @Test
    void readReplyCapsBufferAt4096Bytes() {
        var oversized = new byte[5000];
        java.util.Arrays.fill(oversized, (byte) 'A');

        assertThatThrownBy(() -> ClamAvScanner.readReply(new ByteArrayInputStream(oversized)))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("4096");
    }

    @Test
    void readReplyThrowsOnEofWithoutNul() {
        var partial = new ByteArrayInputStream("stream: OK".getBytes(StandardCharsets.US_ASCII));

        assertThatThrownBy(() -> ClamAvScanner.readReply(partial))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("ClamAV closed connection before replying");
    }

    @Test
    void readReplyReturnsNulTerminatedAsciiReply() throws IOException {
        var valid = new ByteArrayInputStream("stream: OK\0".getBytes(StandardCharsets.US_ASCII));

        assertThat(ClamAvScanner.readReply(valid)).isEqualTo("stream: OK");
    }
}
