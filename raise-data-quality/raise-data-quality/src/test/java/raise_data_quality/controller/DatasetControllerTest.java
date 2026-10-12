package raise_data_quality.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class DatasetControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @Test
    void uploadReturnsFileNameAndSize() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "sample.csv",
                "text/csv",
                "id,name\n1,Ada".getBytes()
        );

        mockMvc.perform(multipart("/api/datasets/upload").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileName").value("sample.csv"))
                .andExpect(jsonPath("$.sizeBytes").value(file.getSize()));
    }
}
