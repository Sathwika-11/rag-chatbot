package com.example.ragchatbot.controller;

import com.example.ragchatbot.service.RagService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.ResponseEntity;
import java.io.File;

@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final RagService ragService;

    public DocumentController(RagService ragService) {
        this.ragService = ragService;
    }

    @PostMapping("/upload")
    public ResponseEntity<String> upload(@RequestParam("file") MultipartFile file) {
        try {
            String path = System.getProperty("user.dir") + "/uploads/" + file.getOriginalFilename();
            new File(System.getProperty("user.dir") + "/uploads/").mkdirs();
            file.transferTo(new File(path));
            ragService.processDocument(path);
            return ResponseEntity.ok("Document uploaded & indexed successfully");
        } catch (Exception e) {
            return ResponseEntity.internalServerError()
                    .body("Error uploading file: " + e.getMessage());
        }
    }
}
