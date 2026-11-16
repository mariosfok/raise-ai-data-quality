
package raise_data_quality.service.csv;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public class CsvBatchReader implements AutoCloseable {

    // Findings are located by batch number, so every component that reports a batch
    // must read with the same size.
    public static final int DEFAULT_BATCH_SIZE = 1000;

    private final Reader reader;
    private final CSVParser parser;
    private final Iterator<CSVRecord> iterator;
    private final List<String> headers;

    private long rowNumber = 0;

    public CsvBatchReader(InputStream inputStream) throws IOException {

        this.reader = new InputStreamReader(
                inputStream,
                StandardCharsets.UTF_8
        );

        CSVFormat format = CSVFormat.RFC4180.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .build();

        this.parser = new CSVParser(reader, format);
        this.iterator = parser.iterator();

        List<String> normalizedHeaders = new ArrayList<>();

        List<String> rawHeaders = parser.getHeaderNames();

        for (int i = 0; i < rawHeaders.size(); i++) {
            String header = rawHeaders.get(i).trim();

            if (i == 0 && header.startsWith("\uFEFF")) {
                header = header.substring(1);
            }

            normalizedHeaders.add(header);
        }

        this.headers = List.copyOf(normalizedHeaders);    }

    public List<String> getHeaders() {
        return headers;
    }

    public List<CsvRow> readBatch(int batchSize) {

        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be greater than zero"
            );
        }

        List<CsvRow> batch = new ArrayList<>(batchSize);

        while (batch.size() < batchSize && iterator.hasNext()) {

            CSVRecord record = iterator.next();

            List<String> values = new ArrayList<>(record.size());

            for (int i = 0; i < record.size(); i++) {
                values.add(record.get(i));
            }

            rowNumber++;

            batch.add(new CsvRow(
                    rowNumber,
                    List.copyOf(values),
                    headers.size(),
                    record.size(),
                    record.isConsistent()
            ));
        }

        return batch;
    }

    @Override
    public void close() throws IOException {
        parser.close();
    }

    public record CsvRow(
            long rowNumber,
            List<String> values,
            int expectedColumnCount,
            int actualColumnCount,
            boolean consistent
    ) {

        // Διατηρεί συμβατότητα με την παλιά μορφή του CsvRow.
        public CsvRow(long rowNumber, List<String> values) {
            this(
                    rowNumber,
                    values,
                    values.size(),
                    values.size(),
                    true
            );
        }
    }
}
