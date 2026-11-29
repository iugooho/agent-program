-- 规划会话：把"实时对话"的会话体系与行程生成（agent run）绑在一起。
--
-- 背景：需求「阶段二：AI 对话」只把对话做了落库，规划通道（POST /trips）的事件
-- 没有监听者，成稿也不回写消息，导致对话里排完行程就断了。这里加三列把两头接上：
--
-- 1. thread_id：前端在一次对话里固定的 conversationId，是会话的稳定身份。
--    为什么不用 trip_id 当身份：智能体侧一个 tripId 只能 generate 一次（重复调用会
--    返回 409），所以规划页每问一轮就换一个 tripId，只有线程号是一轮贯穿的。
-- 2. trip_id：最近一轮的行程标识，重进会话时用它取成稿。
-- 3. latest_run_id：最近一次 agent run，避免前端靠猜。

ALTER TABLE conversations ADD COLUMN thread_id VARCHAR(64) NULL;

ALTER TABLE conversations ADD COLUMN trip_id VARCHAR(64) NULL;

ALTER TABLE conversations ADD COLUMN latest_run_id VARCHAR(64) NULL;

CREATE INDEX idx_conversations_thread_id ON conversations (user_id, thread_id);

CREATE INDEX idx_conversations_trip_id ON conversations (user_id, trip_id);
