[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# Запуск фронтенда (Vite dev-сервер) в отдельном окне.

$front = "D:\JavaIntelProgs\dissertation-front"

if (-not (Test-Path (Join-Path $front "node_modules"))) {
    Write-Host "node_modules не найден — выполняется npm install..." -ForegroundColor Yellow
    Start-Process -FilePath "cmd.exe" -ArgumentList "/c", "cd /d `"$front`" && npm install" -Wait
}

Write-Host "Запуск фронтенда: http://localhost:5173" -ForegroundColor Green
Start-Process -FilePath "cmd.exe" -ArgumentList "/c", "cd /d `"$front`" && npm run dev" -WorkingDirectory $front
Write-Host "Откройте http://localhost:5173 в браузере."
