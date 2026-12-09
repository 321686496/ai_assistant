create table interviews (
    id varchar(36) primary key,
    user_id varchar(36) not null,
    title varchar(255) not null default '',
    status varchar(16) not null default 'LIVE',
    scenario_id varchar(32) not null default '',
    started_at timestamp with time zone not null,
    ended_at timestamp with time zone,
    duration_sec double precision not null default 0,
    audio_path varchar(512) not null default '',
    audio_bytes bigint not null default 0,
    minutes_billed integer not null default 0,
    created_at timestamp with time zone not null,
    version bigint not null default 0
);

create index idx_interviews_user_started on interviews (user_id, started_at desc);
create index idx_interviews_status on interviews (status);

create table utterances (
    id varchar(36) primary key,
    interview_id varchar(36) not null,
    seq integer not null default 0,
    speaker varchar(16) not null default 'unknown',
    text text not null,
    start_ms integer not null default 0,
    end_ms integer not null default 0
);

create index idx_utterances_interview_seq on utterances (interview_id, seq);
create index idx_utterances_interview_start on utterances (interview_id, start_ms);

create table answers (
    id varchar(36) primary key,
    interview_id varchar(36) not null,
    question_refs text not null default '[]',
    question_text text not null default '',
    answer_text text not null default '',
    rag_refs text not null default '[]',
    latency_ms integer not null default 0,
    created_at timestamp with time zone not null
);

create index idx_answers_interview_created on answers (interview_id, created_at);

create table scenarios (
    id varchar(32) primary key,
    title varchar(128) not null,
    description varchar(500) not null default '',
    category varchar(32) not null default '通用',
    difficulty varchar(16) not null default '中等',
    duration_min integer not null default 20,
    questions text not null default '[]',
    is_active boolean not null default true,
    sort_order integer not null default 0,
    created_at timestamp with time zone not null default now()
);

create index idx_scenarios_active_sort on scenarios (is_active, sort_order);

insert into scenarios (id, title, description, category, difficulty, duration_min, questions, is_active, sort_order) values
('00000000000000000000000000000001', '后端工程师 · 技术一面', '数据库 / 缓存 / 排查思路 / 系统设计，一面的标准难度', '后端开发', '中等', 30,
 $json$[{"q":"请介绍一下你最熟悉的技术栈，以及用它做过最有挑战的项目","guide":"背景-职责-方案-结果的结构化表达，突出量化成果与个人贡献"},{"q":"讲讲 MySQL 索引的底层数据结构，为什么用 B+ 树而不是哈希表或红黑树","guide":"B+ 树矮胖少 IO、叶子节点链表利于范围查询；哈希不支持范围与排序；红黑树层数深"},{"q":"什么是事务？隔离级别有哪些，分别解决什么问题","guide":"ACID；读未提交/读已提交/可重复读/串行化与脏读、不可重复读、幻读的对应关系"},{"q":"线上接口突然变慢，你会如何排查","guide":"监控定位→日志→慢查询/EXPLAIN→线程池与 GC→下游依赖，有层次有闭环，不说空话"},{"q":"Redis 为什么快？持久化方式有哪些，各自的优缺点","guide":"内存+单线程+IO 多路复用；RDB 快照与 AOF 日志在恢复速度、数据安全上的权衡"},{"q":"如何设计一个短链接服务","guide":"发号器/哈希映射、302 跳转、缓存、碰撞处理、过期与访问统计"},{"q":"你有什么想问我们的吗","guide":"反问体现思考深度：业务方向、团队构成、技术挑战"}]$json$, true, 1),
('00000000000000000000000000000002', '前端工程师 · 技术面', 'JS 基础 / 渲染原理 / 框架思想 / 性能优化', '前端开发', '中等', 25,
 $json$[{"q":"谈谈你对闭包的理解，举一个实际应用场景","guide":"词法作用域与变量驻留；防抖节流/柯里化等应用；注意内存泄漏风险"},{"q":"浏览器从输入 URL 到页面渲染发生了什么","guide":"DNS→TCP/TLS→HTTP→DOM/CSSOM→渲染树→布局绘制；可延伸缓存与重排重绘"},{"q":"虚拟 DOM 和 diff 算法解决什么问题？key 的作用是什么","guide":"声明式到命令式的映射、最小化真实 DOM 操作；key 保证复用与正确更新"},{"q":"说说事件循环，宏任务和微任务的区别","guide":"调用栈→Web API→任务队列；Promise 微任务先于 setTimeout 宏任务执行"},{"q":"首屏加载慢如何优化","guide":"体积（压缩/按需/Tree-shaking）、加载策略（懒加载/预加载/CDN/SSR）、缓存三层面"},{"q":"跨域是什么？解决方案有哪些","guide":"同源策略动机；CORS 简单/预检请求；开发代理、网关、WebSocket 等替代方案"},{"q":"你有什么想问我们的吗","guide":"反问体现思考深度"}]$json$, true, 2),
('00000000000000000000000000000003', '产品经理 · 综合面', '需求能力 / 数据思维 / 产品价值观 / 开放题', '产品', '中等', 25,
 $json$[{"q":"介绍一个你做过的需求，从发现到上线的完整过程","guide":"问题定义→调研→方案→优先级→跟进→复盘，用数据佐证每个决策"},{"q":"你如何理解用户价值和商业价值的平衡","guide":"结合案例说明取舍逻辑，不空谈概念"},{"q":"如果核心数据指标突然下跌 20%，你会怎么排查","guide":"先核实统计口径→按渠道/版本/人群/端拆维度→外部因素→回溯产品改动"},{"q":"给你一个新功能，你如何决定做不做","guide":"需求真伪验证、ROI 评估、MVP 最小验证、竞品与数据支撑"},{"q":"微信为什么不做消息已读回执","guide":"社交压力与隐私、产品克制；考察产品价值观而非标准答案"},{"q":"你有什么想问我们的吗","guide":"反问体现思考深度"}]$json$, true, 3),
('00000000000000000000000000000004', '行为面试 · 通用素质面', '自我介绍 / STAR 案例 / 动机与规划，适用于所有岗位', '通用', '简单', 20,
 $json$[{"q":"请做一个 2 分钟左右的自我介绍","guide":"与岗位强相关的经历+亮点+动机，结构清晰不超时"},{"q":"讲一个你攻克过的最难的问题（STAR 法）","guide":"情境-任务-行动-结果完整，突出个人贡献与思考过程"},{"q":"讲一次你和同事发生分歧的经历，最后怎么解决的","guide":"对事不对人、数据与事实说话、达成共识并有反思"},{"q":"你最大的缺点是什么","guide":"真实且不影响核心能力，附正在采取的改进动作，避免套路化"},{"q":"为什么选择我们公司和这个岗位","guide":"展示对公司的了解程度，动机与岗位要求匹配"},{"q":"未来 3-5 年的职业规划是什么","guide":"与岗位成长路径一致，务实不浮夸"},{"q":"你有什么想问我们的吗","guide":"反问体现思考深度"}]$json$, true, 4),
('00000000000000000000000000000005', '算法工程师 · 机器学习面', '项目深挖 / 基础理论 / 大模型 / 实验设计', '算法', '困难', 30,
 $json$[{"q":"介绍一个你做过的 ML 项目，重点讲特征工程和模型选型","guide":"业务问题→数据→特征→模型→评估→上线全链路，量化业务收益"},{"q":"过拟合怎么判断，有哪些应对手段","guide":"训练/验证曲线判断；正则化、Dropout、早停、数据增强、交叉验证"},{"q":"L1 和 L2 正则化的区别及各自的效果","guide":"L1 产生稀疏解可用于特征选择，L2 平滑权重；能从几何或梯度角度解释"},{"q":"讲讲 Transformer 的注意力机制","guide":"QKV 与缩放点积、多头注意力的意义、位置编码、计算复杂度"},{"q":"类别极不均衡的分类问题怎么处理","guide":"重采样/类权重/Focal Loss；评估用 AUC、F1 而非准确率"},{"q":"A/B 实验怎么设计？指标不显著怎么办","guide":"假设检验、样本量与显著性/功效；分层分析找细分人群，警惕多重检验"},{"q":"你有什么想问我们的吗","guide":"反问体现思考深度"}]$json$, true, 5);
