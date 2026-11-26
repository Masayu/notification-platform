package com.appfuxion.notify.campaign.streaming;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PushbackReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Component;

/**
 * Validates the header and counts rows in one streaming pass while copying the bytes to a store.
 * Memory use is constant: records are read one at a time and only the first five are kept.
 */
@Component
public class CsvStreamScanner {

    private static final List<String> REQUIRED = List.of("recipientid", "email", "phone");
    private static final int PREVIEW_ROWS = 5;

    public ScanResult scan(InputStream in, OutputStream copyTo) throws IOException {
        var tee = new TeeInputStream(in, copyTo);
        var reader = new PushbackReader(new InputStreamReader(tee, StandardCharsets.UTF_8), 1);
        skipBom(reader);
        CSVFormat format = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(true).setTrim(true).build();
        int rows = 0;
        List<String[]> preview = new ArrayList<>(PREVIEW_ROWS);
        try (CSVParser parser = format.parse(reader)) {
            boolean headerSeen = false;
            for (CSVRecord record : parser) {
                if (!headerSeen) {
                    validateHeader(record);
                    headerSeen = true;
                    continue;
                }
                rows++;
                if (preview.size() < PREVIEW_ROWS) {
                    preview.add(record.toList().toArray(new String[0]));
                }
            }
            if (!headerSeen) {
                throw new InvalidCsvException("CSV is empty: expected header recipientId,email,phone");
            }
        } catch (UncheckedIOException | IllegalStateException e) {
            throw new InvalidCsvException("Malformed CSV: " + e.getMessage(), e);
        }
        tee.drain();
        return new ScanResult(rows, preview);
    }

    private static void validateHeader(CSVRecord header) {
        List<String> names = header.stream().map(h -> h.trim().toLowerCase()).toList();
        boolean ok = names.size() >= 3 && names.size() <= 4 && names.subList(0, 3).equals(REQUIRED)
                && (names.size() == 3 || names.get(3).equals("timezone"));
        if (!ok) {
            throw new InvalidCsvException("Invalid header '" + String.join(",", header.toList())
                    + "': expected recipientId,email,phone[,timezone]");
        }
    }

    private static void skipBom(PushbackReader reader) throws IOException {
        int first = reader.read();
        if (first != -1 && first != '﻿') {
            reader.unread(first);
        }
    }

    /** Copies everything read from the source to the sink as it is consumed. */
    private static final class TeeInputStream extends InputStream {
        private final InputStream source;
        private final OutputStream sink;

        TeeInputStream(InputStream source, OutputStream sink) {
            this.source = source;
            this.sink = sink;
        }

        @Override
        public int read() throws IOException {
            int b = source.read();
            if (b != -1) {
                sink.write(b);
            }
            return b;
        }

        @Override
        public int read(byte[] buf, int off, int len) throws IOException {
            int n = source.read(buf, off, len);
            if (n > 0) {
                sink.write(buf, off, n);
            }
            return n;
        }

        void drain() throws IOException {
            byte[] buf = new byte[8192];
            while (read(buf, 0, buf.length) != -1) {
                // copy any bytes the parser did not consume (trailing blank lines)
            }
        }
    }
}
