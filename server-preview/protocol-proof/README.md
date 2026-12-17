# 隔离协议验收：访问令牌进入岗位对比

这是可选测试，不在根项目或默认身份库的构建中。它启动 **官方 Spring Authorization Server（Spring Security 7.2.0）**，仅监听 `127.0.0.1` 随机 HTTPS 端口；不启动 SkillMatch 的 HTTP 服务。不用真实账号、数据库、岗位、密钥或开放端口。测试退出后即关闭本机授权服务，脚本删除临时 CA、TLS 私钥和信任材料。不要在生产环境执行。

## 运行

需要完整 JDK 21、Maven 3.9.9、Python 3、OpenSSL 和 Bash。在隔离的已验证官方 Maven 缓存上，从仓库根目录运行：

```sh
umask 022
chmod 644 server-preview/pom.xml
mvn -o -C -B -ntp -f server-preview/pom.xml clean verify
python3 server-preview/verify_boundary.py
mvn -o -C -B -ntp -f comparison-core/pom.xml clean verify
python3 comparison-core/verify_boundary.py
bash server-preview/protocol-proof/run-proof.sh
```

也可以显式传 `-Dproof.identity=/绝对路径/server-preview.jar`、`-Dproof.comparison=/绝对路径/comparison-core.jar` 使用已独立校验的两份成品。测试以类来源核对 Guard、评分和对比门面都从指定 JAR 加载，不接受 `target/classes` 或源码复制。仅在测试类路径编译合成授权和对比桥。`run-proof.sh` 不会下载依赖；在可信的独立缓存预取此 POM 的依赖后再运行。

## 断言

1. 使用短期 CA、IP SAN 及主机验证。启动仅向两个预批准完整地址发 GET，禁代理及重定向，限制读取时间和大小，元数据的 issuer 与 jwks_uri 逐字匹配。只接受唯一指定 RSA 签名公钥，不动态取钥。旧固定公钥入口不变。
2. 合成学生凭据只用于发行端登录，OAuth 客户端无密钥。真实授权码 + S256 PKCE，核对预登记回调与 state。在发行端成功保存授权而尚未返回响应时，从实际签发的 access token 的声明建立登记，绑定独立已有的合成学生授权；比较请求不能补齐登记。客户端把响应中的 access token 原样交给原 Guard。
3. ABD 批次按两次一致的授权观察和完整候选计算，仅按用户选择顺序返回 `[102,101]`，区间均为 65.0，核对最小返回列。错误 PKCE、发行失败或不受信 TLS 拒绝；ID token、错误受众或客户端、仅 openid 不查业务；缺登记不读自评；第一次读取后撤权不读第二次自评、也不返回上次结果。异常元数据和 JWK 另有纯离线解析测试。
4. 取钥只发生在启动。该测试不证明生产身份提供方或撤权事务正确，不验证密钥轮换，不表明已有 API、用户或上线许可。
