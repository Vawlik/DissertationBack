package org.example.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.example.model.Report;
import org.example.repository.ReportRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
@CrossOrigin(origins = "http://localhost:5173")
public class ReportController {

    private final ReportRepository reportRepository;
    private final ObjectMapper objectMapper;

    @GetMapping
    public ResponseEntity<List<Report>> getAllReports() {
        return ResponseEntity.ok(reportRepository.findAll());
    }

    @PostMapping("/generate")
    public ResponseEntity<Report> generateReport(@RequestBody Map<String, Object> data) {
        try {
            String comparisonTable = objectMapper.writeValueAsString(data.get("scores"));

            Report report = Report.builder()
                    .title((String) data.get("title"))
                    .summary((String) data.get("summary"))
                    .comparisonTable(comparisonTable)
                    .recommendedStrategy((String) data.get("recommendedStrategy"))
                    .generatedAt(LocalDateTime.now())
                    .build();

            return ResponseEntity.ok(reportRepository.save(report));
        } catch (Exception e) {
            e.printStackTrace();
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteReport(@PathVariable Long id) {
        reportRepository.deleteById(id);
        return ResponseEntity.ok().build();
    }
}