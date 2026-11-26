package com.appfuxion.notify.campaign.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class CsvStreamScannerTest {

    private final CsvStreamScanner scanner = new CsvStreamScanner();

    private ScanResult scan(String csv) throws IOException {
        return scanner.scan(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), OutputStream.nullOutputStream());
    }

    @Test
    void countsRowsAndKeepsFirstFive() throws IOException {
        ScanResult r = scan("recipientId,email,phone\nr1,a@b.com,+60123456789\nr2,c@d.com,\nr3,,\nr4,,\nr5,,\nr6,,\n");
        assertThat(r.rowCount()).isEqualTo(6);
        assertThat(r.firstRows()).hasSize(5);
        assertThat(r.firstRows().get(0)).containsExactly("r1", "a@b.com", "+60123456789");
    }

    @Test
    void toleratesBomCrlfBlankLinesAndQuotedCommas() throws IOException {
        String csv = "﻿recipientId,email,phone\r\n\"r,1\",\"Doe, Jane <a@b.com>\",+60123456789\r\n\r\nr2,x@y.com,\r\n";
        ScanResult r = scan(csv);
        assertThat(r.rowCount()).isEqualTo(2);
        assertThat(r.firstRows().get(0)[0]).isEqualTo("r,1");
    }

    @Test
    void headerIsCaseInsensitiveAndTimezoneColumnIsOptional() throws IOException {
        assertThat(scan("RecipientId,Email,Phone,Timezone\nr1,a@b.com,,Asia/Singapore\n").rowCount()).isEqualTo(1);
    }

    @Test
    void headerOnlyFileHasZeroRows() throws IOException {
        assertThat(scan("recipientId,email,phone\n").rowCount()).isZero();
    }

    @Test
    void wrongHeaderIsRejected() {
        assertThatThrownBy(() -> scan("id,mail,tel\nr1,a@b.com,1\n")).isInstanceOf(InvalidCsvException.class);
    }

    @Test
    void emptyFileIsRejected() {
        assertThatThrownBy(() -> scan("")).isInstanceOf(InvalidCsvException.class);
    }

    @Test
    void copiesAllInputBytesToTheOutput() throws IOException {
        String csv = "recipientId,email,phone\nr1,a@b.com,\n";
        ByteArrayOutputStream copy = new ByteArrayOutputStream();
        scanner.scan(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), copy);
        assertThat(copy.toString(StandardCharsets.UTF_8)).isEqualTo(csv);
    }

    @Test
    void scansMillionsOfRowsInConstantMemory() throws IOException {
        // Generated on the fly (never materialised). Surefire runs with a 384 MB heap, so holding
        // 2 million parsed rows would fail this test.
        int rows = 2_000_000;
        ScanResult r = scanner.scan(new GeneratedCsv(rows), OutputStream.nullOutputStream());
        assertThat(r.rowCount()).isEqualTo(rows);
    }

    private static final class GeneratedCsv extends InputStream {
        private final int rows;
        private int row = -1;
        private byte[] current = "recipientId,email,phone\n".getBytes(StandardCharsets.UTF_8);
        private int pos;

        GeneratedCsv(int rows) {
            this.rows = rows;
        }

        @Override
        public int read() {
            while (pos >= current.length) {
                row++;
                if (row >= rows) {
                    return -1;
                }
                current = ("r" + row + ",user" + row + "@example.com,+60123456789\n").getBytes(StandardCharsets.UTF_8);
                pos = 0;
            }
            return current[pos++];
        }
    }
}
