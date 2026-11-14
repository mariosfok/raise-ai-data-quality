package raise_data_quality.service.csv;

import java.io.IOException;
import java.io.InputStream;

@FunctionalInterface
public interface CsvInputSupplier {

    InputStream open() throws IOException;
}