-- 首次初始化时执行（POSTGRES_DB 已经建好 tripstar_kg）。
-- LangGraph 的 checkpoint / run 台账 / 长期记忆都写这个库，单独一个库便于备份与清理。
SELECT 'CREATE DATABASE tripstar_checkpoint OWNER postgres'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'tripstar_checkpoint')
\gexec

-- TripPlanner（hbtest）这套 agent 自己的存档库，与上面共享的 tripstar_checkpoint 分开，
-- 避免两套 agent 的 run / thread 混在一个库里。
SELECT 'CREATE DATABASE tp_checkpoint OWNER postgres'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'tp_checkpoint')
\gexec
