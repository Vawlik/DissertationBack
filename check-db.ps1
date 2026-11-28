Write-Host "`n=== ПРОВЕРКА ДАННЫХ В БАЗЕ ===" -ForegroundColor Green

# Проверяем стратегии
Write-Host "`n1. Стратегии:" -ForegroundColor Yellow
docker-compose exec postgres psql -U postgres -d cache_evaluation_db -c "SELECT id, name, type FROM strategies;"

# Проверяем метрики
Write-Host "`n2. Метрики:" -ForegroundColor Yellow
docker-compose exec postgres psql -U postgres -d cache_evaluation_db -c "SELECT id, application_id, total_requests FROM metrics;"

# Проверяем результаты кэша
Write-Host "`n3. Результаты кэширования:" -ForegroundColor Yellow
docker-compose exec postgres psql -U postgres -d cache_evaluation_db -c "SELECT cr.id, cr.metric_id, cr.strategy_id, cr.load_pattern, cr.hit_rate, cr.avg_latency FROM cache_results cr;"