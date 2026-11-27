-- Файл автоматически выполнится при первом запуске контейнера

-- Создаем таблицы (если не используются JPA ddl-auto)
-- Но для лабы лучше пусть Hibernate сам создаст через ddl-auto=update

-- Можно добавить тестовые данные прямо здесь
INSERT INTO strategies (name, type, description, config, efficiency_score) VALUES
                                                                               ('Redis Standalone', 'in-memory', 'Одиночный инстанс Redis',
                                                                                '{"host": "localhost", "port": 6379}'::jsonb, 0.0),
                                                                               ('Redis Cluster', 'distributed', 'Кластер Redis',
                                                                                '{"nodes": 3, "replicas": 1}'::jsonb, 0.0),
                                                                               ('Memcached', 'in-memory', 'Memcached кэш',
                                                                                '{"servers": ["localhost:11211"]}'::jsonb, 0.0)
    ON CONFLICT (name) DO NOTHING;