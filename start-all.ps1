[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# Полный запуск системы СППР: PostgreSQL (Docker) + бекенд + фронтенд.

Write-Host "=== 1. PostgreSQL ===" -ForegroundColor Cyan
$dockerUp = docker ps --format "{{.Names}}" 2>$null | Select-String "cache_eval_db"
if (-not $dockerUp) {
    docker compose -f "$PSScriptRoot\docker-compose.yml" up -d
    Start-Sleep -Seconds 5
}
Write-Host "PostgreSQL: ОК"

Write-Host "=== 2. Бекенд ===" -ForegroundColor Cyan
& "$PSScriptRoot\start-backend.ps1"

Write-Host "=== 3. Фронтенд ===" -ForegroundColor Cyan
& "$PSScriptRoot\start-frontend.ps1"

Write-Host ""
Write-Host "Система запускается. Откройте http://localhost:5173" -ForegroundColor Green
Write-Host "Учётки: admin/admin (администратор), user/user (пользователь), либо «Войти как гость»."
