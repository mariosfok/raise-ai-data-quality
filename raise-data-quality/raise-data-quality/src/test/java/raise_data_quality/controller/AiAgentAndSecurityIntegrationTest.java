package raise_data_quality.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests covering invalid CSV/metadata uploads and JDBC URL security validation
 * under default local settings (API key empty, database endpoints enabled).
 */
@SpringBootTest
@AutoConfigureMockMvc
class AiAgentAndSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void uploadWithNonCsvExtension_returns400StructuredError() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "dataset",
                "notes.txt",
                "text/plain",
                "hello world".getBytes(StandardCharsets.UTF_8)
        );

        mockMvc.perform(multipart("/api/ai/agent/upload").file(file))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.source").value("spring-boot"))
                .andExpect(jsonPath("$.retryable").value(false));
    }

    @Test
    void uploadWithEmptyCsv_returns400StructuredError() throws Exception {
        MockMultipartFile emptyFile = new MockMultipartFile(
                "dataset",
                "empty.csv",
                "text/csv",
                new byte[0]
        );

        mockMvc.perform(multipart("/api/ai/agent/upload").file(emptyFile))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void uploadWithInvalidMetadataJson_returns400StructuredError() throws Exception {
        MockMultipartFile csvFile = new MockMultipartFile(
                "dataset",
                "people.csv",
                "text/csv",
                "id,age\n1,30\n".getBytes(StandardCharsets.UTF_8)
        );
        MockMultipartFile badMetadata = new MockMultipartFile(
                "metadata",
                "metadata.json",
                "application/json",
                "{not-json".getBytes(StandardCharsets.UTF_8)
        );

        mockMvc.perform(multipart("/api/ai/agent/upload").file(csvFile).file(badMetadata))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:h2:mem:test",
            "jdbc:sqlite:/tmp/local.db",
            "jdbc:postgresql://localhost:5432/test?socketFactory=evil.Factory"
    })
    void databaseConnect_rejectsLocalDriversAndDangerousJdbcParams(String disallowedUrl) throws Exception {
        String body = """
                {
                  "jdbcUrl": "%s",
                  "username": "tester",
                  "password": "secret"
                }
                """.formatted(disallowedUrl);

        mockMvc.perform(post("/api/database/connect")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void schemaSuggest_fallsBackToProfileSchemaForWideCsvWhenPythonUnavailable() throws Exception {
        String header = "CountryCode,ShortName,TableName,LongName,Alpha2Code,CurrencyUnit,SpecialNotes,"
                + "Region,IncomeGroup,Wb2Code,NationalAccountsBaseYear,NationalAccountsReferenceYear,"
                + "SnaPriceValuation,LendingCategory,OtherGroups,SystemOfNationalAccounts,"
                + "AlternativeConversionFactor,PppSurveyYear,BalanceOfPaymentsManualInUse,"
                + "ExternalDebtReportingStatus,SystemOfTrade,GovernmentAccountingConcept,"
                + "ImfDataDisseminationStandard,LatestPopulationCensus,LatestHouseholdSurvey,"
                + "SourceOfMostRecentIncomeAndExpenditureData,VitalRegistrationComplete,"
                + "LatestAgriculturalCensus,LatestIndustrialData,LatestTradeData,LatestWaterWithdrawalData";
        String row1 = "AFG,Afghanistan,Afghanistan,Islamic State of Afghanistan,AF,Afghan afghani,"
                + "Notes,South Asia,Low income,AF,2002/03,,VAB,IDA,HIPC,1993,,,,Actual,General,Central,"
                + "GDDS,1979,MICS,IHS,,2013/14,,2013.0,2000.0";
        String row2 = "ALB,Albania,Albania,Republic of Albania,AL,Albanian lek,,Europe & Central Asia,"
                + "Upper middle income,AL,Rescaled,1996,VAB,IBRD,,1993,,Rolling,BPM6,Actual,General,"
                + "Budgetary,GDDS,2011,DHS,LSMS,Yes,2012,2011.0,2013.0,2006.0";
        String csv = header + "\n" + row1 + "\n" + row2 + "\n";

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "countries.csv",
                "text/csv",
                csv.getBytes(StandardCharsets.UTF_8)
        );

        mockMvc.perform(multipart("/api/schema/suggest").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("profile_fallback"))
                .andExpect(jsonPath("$.payloadSchema.properties.CountryCode.type").value("string"))
                // CsvProfilerService classifies whole-valued floats like "2011.0" as integer
                .andExpect(jsonPath("$.payloadSchema.properties.LatestIndustrialData.type").value("integer"))
                .andExpect(jsonPath("$.payloadSchema.properties.LatestPopulationCensus.type").value("integer"))
                .andExpect(jsonPath("$.madmp.dmp.dataset[0].payload_schema.properties.CountryCode.type").value("string"))
                .andExpect(jsonPath("$.warnings[0]").isNotEmpty());
    }
}
