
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

    public String ask(
            AnalystSession session,
            String question
    ) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException(
                    "Question cannot be empty."
            );
        }

        List<ChatMessage> previousMessages =
                session.getHistory();

        String answer = pythonAgentClient.ask(
                question,
                session.getProfile(),
                previousMessages
        );

        // Store the conversation only after receiving an answer.
        session.addMessage(
                new ChatMessage("user", question)
        );

        session.addMessage(
                new ChatMessage("assistant", answer)
        );

        return answer;
    }
}
