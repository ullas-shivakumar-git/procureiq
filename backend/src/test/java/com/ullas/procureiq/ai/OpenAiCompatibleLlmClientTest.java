package com.ullas.procureiq.ai;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiCompatibleLlmClientTest {

    @Test
    void appendsPathForOpenAi() {
        assertThat(OpenAiCompatibleLlmClient.chatCompletionsUrl("https://api.openai.com/v1/"))
                .isEqualTo("https://api.openai.com/v1/chat/completions");
    }

    @Test
    void keepsAzureApiVersionQuery() {
        assertThat(OpenAiCompatibleLlmClient.chatCompletionsUrl(
                "https://zycus.openai.azure.com/openai/deployments/gpt4o?api-version=2024-10-21"))
                .isEqualTo("https://zycus.openai.azure.com/openai/deployments/gpt4o/chat/completions?api-version=2024-10-21");
    }
}
