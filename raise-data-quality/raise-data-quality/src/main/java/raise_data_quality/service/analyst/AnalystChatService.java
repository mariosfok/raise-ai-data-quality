package raise_data_quality.service.analyst;

import org.springframework.stereotype.Service;
import raise_data_quality.service.analyst.model.AnalystSession;
import raise_data_quality.service.analyst.model.ChatMessage;

import java.util.List;

@Service
public class AnalystChatService {

    private final PythonAgentClient pythonAgentClient;

    public AnalystChatService(PythonAgentClient pythonAgentClient) {
        this.pythonAgentClient = pythonAgentClient;
    }

    public PythonAgentClient.AgentChatResponse askDetailed(AnalystSession session, String question) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("Question cannot be empty.");
        }

        List<ChatMessage> previousMessages = session.getHistory();

        PythonAgentClient.AgentChatResponse response = pythonAgentClient.askDetailed(
                session.getSessionId(),
                question,
                session.getProfile(),
                session.getDataQualityFindings(),
                session.getSchemaDefinition(),
                previousMessages
        );

        session.addMessage(new ChatMessage("user", question));
        session.addMessage(new ChatMessage("assistant", response.answer()));

        return response;
    }

    public String ask(AnalystSession session, String question) {
        return askDetailed(session, question).answer();
    }
}
