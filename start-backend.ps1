[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# Запуск бекенда СППР отдельным (отвязанным) процессом.
# Логи пишутся в backend.log / backend-err.log рядом со скриптом.
# Требуется: PostgreSQL в Docker (docker compose up -d) и JDK 21.

$jar = Join-Path $PSScriptRoot "target\DissertationBack-1.0-SNAPSHOT.jar"

if (-not (Test-Path $jar)) {
    Write-Host "Jar не найден: $jar" -ForegroundColor Red
    Write-Host "Сначала выполните сборку: mvn package -DskipTests" -ForegroundColor Yellow
    exit 1
}

# Если бекенд уже работает — не запускаем второй
$port8080 = Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue
if ($port8080) {
    Write-Host "Порт 8080 уже занят — бекенд, вероятно, уже запущен." -ForegroundColor Yellow
    exit 0
}

# Локальный секрет подписи JWT: без него приложение работает с демонстрационным секретом
if (-not (Test-Path (Join-Path $PSScriptRoot 'config\application.properties'))) {
    & (Join-Path $PSScriptRoot 'new-jwt-secret.ps1')
}

$java = "$env:USERPROFILE\.jdks\temurin-21.0.12.1\bin\java.exe"
if (-not (Test-Path $java)) { $java = "java" }

Write-Host "Запуск бекенда: http://localhost:8080" -ForegroundColor Green
Start-Process -FilePath $java `
    -ArgumentList "-jar", "`"$jar`"" `
    -WorkingDirectory $PSScriptRoot `
    -WindowStyle Hidden `
    -RedirectStandardOutput (Join-Path $PSScriptRoot "backend.log") `
    -RedirectStandardError  (Join-Path $PSScriptRoot "backend-err.log")

Write-Host "Процесс отвязан от этого окна и продолжит работать после его закрытия."
Write-Host "Логи: backend.log и backend-err.log. Проверка: http://localhost:8080/api/strategies"
