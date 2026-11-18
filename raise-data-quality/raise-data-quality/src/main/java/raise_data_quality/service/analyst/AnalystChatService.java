package raise_data_quality.service.analyst;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import raise_data_quality.service.AiService;
import raise_data_quality.service.analyst.model.AnalystSession;
import raise_data_quality.service.analyst.model.ChatMessage;

import java.util.List;

@Service
public class AnalystChatService {

    private final AiService aiService;
    private final ObjectMapper objectMapper;

    public AnalystChatService(
            AiService aiService,
            ObjectMapper objectMapper
    ) {
        this.aiService = aiService;
        this.objectMapper = objectMapper;
    }

    public String ask(
            AnalystSession session,
            String question
    ) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException(
                    "Question cannot be empty."
            );
        }

        try {
            String profileJson = objectMapper.writeValueAsString(
                    session.getProfile()
            );

            List<ChatMessage> previousMessages =
                    session.getHistory();

            String historyJson = objectMapper.writeValueAsString(
                    previousMessages
            );

            String answer = aiService.analyzeDatasetQuestion(
                    profileJson,
                    historyJson,
                    question
            );

            // Store the conversation only after receiving an answer.
            session.addMessage(
                    new ChatMessage("user", question)
            );

            session.addMessage(
                    new ChatMessage("assistant", answer)
            );

            return answer;

        } catch (JacksonException e) {
            throw new IllegalStateException(
                    "Could not prepare dataset information for AI analysis.",
                    e
            );
        }
    }
}