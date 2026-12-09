# 旧版 JSON 数据迁移工具

工具使用 Java 21 与 Spring Boot 3.5.x，读取旧版导出的 JSON 数组并执行字段校验、batchId 去重、资源计数与无效记录汇总。记录结构：

```json
[
  {"batchId":"batch-001","resourceType":"user","recordId":"user-1","payload":"{\"name\":\"Example\"}"}
]
```

支持的 `resourceType`：`user`、`interview`、`knowledgeDocument`、`report`。

在 `springcloud-v2/` 目录运行：

```sh
mvn -f tools/legacy-migration/pom.xml test
mvn -f tools/legacy-migration/pom.xml spring-boot:run -Dspring-boot.run.arguments="--input=legacy-export.json"
mvn -f tools/legacy-migration/pom.xml spring-boot:run -Dspring-boot.run.arguments="--input=legacy-export.json --import"
```

默认是 `--dry-run`。`--import` 只输出将通过目标服务 API 导入的有效资源清单，不连接数据库、不写入数据。工具不连接旧版数据库，也不直接操作服务数据库。当前 Maven 编译要求 Java 21；Java 17 下会因 `release version 21 not supported` 无法编译。
