package com.example.ragchatbot.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.handler.timeout.ReadTimeoutHandler;
import io.netty.handler.timeout.WriteTimeoutHandler;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import reactor.netty.http.client.HttpClient;

import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Service
public class RagService {

    @Value("${groq.api.key}")
    private String groqApiKey;

    private final List<String> chunks = new ArrayList<>();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final WebClient webClient = WebClient.builder()
            .baseUrl("https://api.groq.com")
            .codecs(configurer -> configurer
                    .defaultCodecs()
                    .maxInMemorySize(10 * 1024 * 1024)) // ✅ 10MB buffer
            .clientConnector(new ReactorClientHttpConnector(
                    HttpClient.create()
                            .responseTimeout(Duration.ofSeconds(60))
                            .doOnConnected(conn -> conn
                                    .addHandlerLast(new ReadTimeoutHandler(60, TimeUnit.SECONDS))
                                    .addHandlerLast(new WriteTimeoutHandler(60, TimeUnit.SECONDS))
                            )
            ))
            .build();

    // ✅ Process uploaded file
    public void processDocument(String filePath) {
        try {
            String text = extractText(filePath);
            List<String> split = chunkText(text);
            chunks.clear();
            chunks.addAll(split);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // ✅ Extract text
    private String extractText(String filePath) throws Exception {

        if (filePath.endsWith(".pdf")) {
            PDDocument doc = Loader.loadPDF(new File(filePath));
            String text = new PDFTextStripper().getText(doc);
            doc.close();
            return text;

        } else if (filePath.endsWith(".docx")) {
            FileInputStream fis = new FileInputStream(filePath);
            XWPFDocument doc = new XWPFDocument(fis);

            StringBuilder sb = new StringBuilder();
            for (XWPFParagraph p : doc.getParagraphs()) {
                sb.append(p.getText()).append("\n");
            }

            doc.close();
            return sb.toString();

        } else {
            return new String(Files.readAllBytes(Paths.get(filePath)));
        }
    }

    // ✅ Chunking
    private List<String> chunkText(String text) {
        List<String> result = new ArrayList<>();
        String[] sentences = text.split("\\.");

        StringBuilder chunk = new StringBuilder();

        for (String s : sentences) {
            chunk.append(s).append(". ");
            if (chunk.length() > 800) {
                result.add(chunk.toString());
                chunk.setLength(0);
            }
        }

        if (!chunk.isEmpty()) {
            result.add(chunk.toString());
        }

        return result;
    }

    // ✅ Keyword search
    private List<String> searchRelevantChunks(String question) {

        String[] keywords = question.toLowerCase().split("\\s+");

        return chunks.stream()
                .filter(chunk -> {
                    String lower = chunk.toLowerCase();
                    for (String word : keywords) {
                        if (lower.contains(word)) return true;
                    }
                    return false;
                })
                .limit(3)
                .toList();
    }

    // ✅ Chat
    public Map<String, Object> chat(String question) {

        List<String> relevantChunks = searchRelevantChunks(question);

        if (relevantChunks.isEmpty()) {
            return Map.of("answer", "No relevant information found.", "sources", List.of());
        }

        String context = String.join("\n", relevantChunks);

        String prompt = "Use the following context to answer the question.\n\n"
                + "Context:\n" + context
                + "\n\nQuestion: " + question
                + "\n\nAnswer:";

        try {
            Map<String, Object> message = new HashMap<>();
            message.put("role", "user");
            message.put("content", prompt);

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("model", "llama-3.3-70b-versatile");
            requestBody.put("messages", List.of(message));
            requestBody.put("max_tokens", 1000);

            String response = webClient.post()
                    .uri("/openai/v1/chat/completions")
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + groqApiKey)
                    .bodyValue(objectMapper.writeValueAsString(requestBody))
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(60))
                    .block();

            Map result = objectMapper.readValue(response, Map.class);
            List choices = (List) result.get("choices");
            Map first = (Map) choices.get(0);
            Map msg = (Map) first.get("message");

            String answer = (String) msg.get("content");

            // ✅ Trimmed sources so frontend doesn't get huge blobs
            List<String> trimmedSources = relevantChunks.stream()
                    .map(s -> s.substring(0, Math.min(120, s.length())) + "...")
                    .toList();

            return Map.of(
                    "answer", answer,
                    "sources", trimmedSources
            );

        } catch (Exception e) {
            e.printStackTrace(); // ✅ full error in console
            return Map.of("answer", "Error: " + e.getMessage(), "sources", List.of());
        }
    }
}