
package raise_data_quality.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import raise_data_quality.quality.CsvTable;
import raise_data_quality.service.CsvProfilerService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/metadata")
@CrossOrigin(origins = "http://localhost:5173")
public class MetadataController {

    private final CsvProfilerService profilerService;

    public MetadataController(CsvProfilerService profilerService) {
        this.profilerService = profilerService;
    }

    @PostMapping("/profile")
    public CsvProfilerService.DatasetProfile profile(
            @RequestParam("file") MultipartFile file
    ) throws IOException {

        if (file.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The uploaded file is empty."
            );
        }

        String filename = file.getOriginalFilename();

        if (filename == null ||
                !filename.toLowerCase().endsWith(".csv")) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Only CSV files are supported."
            );
        }

        try {

            String content = new String(
                    file.getBytes(),
                    StandardCharsets.UTF_8
            );

            CsvTable table = CsvTable.parse(content);

            if (table.rows().isEmpty()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "The CSV contains no data rows."
                );
            }

            return profilerService.profile(filename, table);

        } catch (IllegalArgumentException e) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    e.getMessage(),
                    e
            );
        }
    }
}
