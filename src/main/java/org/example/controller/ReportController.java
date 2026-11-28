package org.example.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.example.model.Report;
import org.example.model.User;
import org.example.repository.ReportRepository;
import org.example.repository.UserRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Отчёты с привязкой к владельцу (ролевая модель):
 * <ul>
 *   <li>POST /generate — сохранение отчёта от имени текущего пользователя;</li>
 *   <li>GET — пользователь видит свои отчёты, администратор — все;</li>
 *   <li>DELETE — администратор удаляет любые, пользователь только свои.</li>
 * </ul>
 * Класс открыт транзакцией: маппинг DTO обращается к ленивому прокси report.user,
 * а open-in-view отключён (сессия Hibernate живёт только внутри транзакции).
 * Гость (без токена) не имеет доступа: на фронте его отчёты живут в sessionStorage.
 */
@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
@Transactional
public class ReportController {

    private final ReportRepository reportRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;

    /** DTO без вложенной сущности User (не раскрывает учётные данные). */
    public record ReportDto(Long id, String title, String summary, String comparisonTable,
                            String recommendedStrategy, LocalDateTime generatedAt,
                            Long ownerId, String ownerUsername) {
        static ReportDto of(Report r) {
            User owner = r.getUser();
            return new ReportDto(r.getId(), r.getTitle(), r.getSummary(), r.getComparisonTable(),
                    r.getRecommendedStrategy(), r.getGeneratedAt(),
                    owner != null ? owner.getId() : null,
                    owner != null ? owner.getUsername() : null);
        }
    }

    @GetMapping
    public ResponseEntity<?> getAllReports(Authentication authentication) {
        boolean isAdmin = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        List<Report> reports = isAdmin
                ? reportRepository.findAll()
                : reportsOf(authentication.getName());
        return ResponseEntity.ok(reports.stream().map(ReportDto::of).toList());
    }

    @PostMapping("/generate")
    public ResponseEntity<?> generateReport(@RequestBody Map<String, Object> data, Authentication authentication) {
        try {
            String comparisonTable = objectMapper.writeValueAsString(data.get("scores"));
            User owner = userRepository.findByUsername(authentication.getName()).orElse(null);

            Report report = Report.builder()
                    .title((String) data.get("title"))
                    .summary((String) data.get("summary"))
                    .comparisonTable(comparisonTable)
                    .recommendedStrategy((String) data.get("recommendedStrategy"))
                    .generatedAt(LocalDateTime.now())
                    .user(owner)
                    .build();

            return ResponseEntity.ok(ReportDto.of(reportRepository.save(report)));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", "Не удалось создать отчёт"));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteReport(@PathVariable Long id, Authentication authentication) {
        return reportRepository.findById(id)
                .map(report -> {
                    boolean isAdmin = authentication.getAuthorities().stream()
                            .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
                    boolean isOwner = report.getUser() != null
                            && report.getUser().getUsername().equals(authentication.getName());
                    if (!isAdmin && !isOwner) {
                        return ResponseEntity.status(403).body(Map.of(
                                "error", "Удалять можно только свои отчёты"));
                    }
                    reportRepository.delete(report);
                    return ResponseEntity.ok().build();
                })
                .orElse(ResponseEntity.notFound().build());
    }

    private List<Report> reportsOf(String username) {
        return userRepository.findByUsername(username)
                .map(user -> reportRepository.findByUserIdOrderByIdDesc(user.getId()))
                .orElse(List.of());
    }
}
