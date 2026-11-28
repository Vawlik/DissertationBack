[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# Смоук-тест СППР: проверяет, что бекенд жив и метод оценки отвечает.
# Требуется запущенный бекенд (http://localhost:8080).

$BASE = "http://localhost:8080/api"

Write-Host "`n=== 1. Проверка доступности бекенда ===" -ForegroundColor Green
try {
    $strategies = Invoke-RestMethod -Uri "$BASE/strategies" -Method GET -TimeoutSec 5
    Write-Host "Бекенд отвечает. Стратегий в справочнике: $($strategies.Count)" -ForegroundColor Cyan
    $ids = $strategies | ForEach-Object { $_.id }
} catch {
    Write-Host "Бекенд недоступен: $($_.Exception.Message)" -ForegroundColor Red
    exit 1
}

Write-Host "`n=== 2. Многокритериальная оценка (READ_HEAVY, равные веса AHP) ===" -ForegroundColor Green
$body = @{
    strategyIds            = $ids
    loadPattern            = "READ_HEAVY"
    simParams              = $null
    ahpMatrix              = @(@(1, 1, 1), @(1, 1, 1), @(1, 1, 1))
    tcoPrices              = $null
    maxAllowedStalenessMin = 5
} | ConvertTo-Json -Depth 5

try {
    $result = Invoke-RestMethod -Uri "$BASE/evaluation/calculate" -Method POST `
        -ContentType "application/json; charset=utf-8" -Body $body -TimeoutSec 30
    Write-Host "Рекомендация: $($result.recommendedStrategy) (C = $([math]::Round($result.recommendedScore, 4)))" -ForegroundColor Cyan
    Write-Host "Кросс-валидация: $($result.crossValidation.verdict)" -ForegroundColor Cyan
    Write-Host "Парето-фронт: $($result.paretoSet -join ', ')" -ForegroundColor Cyan
    Write-Host "`nРанжирование:" -ForegroundColor Yellow
    $i = 1
    foreach ($r in $result.rankedList) {
        Write-Host "  $i. $($r.strategyName) — TOPSIS $([math]::Round($r.topsisScore, 4))" -ForegroundColor White
        $i++
    }
    Write-Host "Исключено по свежести: $($result.rejected.Count)" -ForegroundColor Yellow
} catch {
    Write-Host "Ошибка оценки: $($_.Exception.Message)" -ForegroundColor Red
    exit 1
}

Write-Host "`n=== 3. Смоук-тест пройден ===" -ForegroundColor Green
