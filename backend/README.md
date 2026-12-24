# 公开版后端代理

公开仓库的 Android 客户端不能内置学校平台 OAuth Basic 凭据。
部署本服务并设置 `AUTH_BASIC_U` 后，将客户端的构建变量 `API_BASE` 设置为该服务地址即可：

```sh
API_BASE='https://your-backend.example' \
AUTH_PUBKEY='（学校登录公钥，公开值，可从学校平台获取）' \
ELEC_SIGN_KEY='phAPI' \
./build.sh
```

服务端环境变量：

- `AUTH_BASIC_U`：学校平台 OAuth Basic 认证串，仅放服务端，不提交仓库；
- `UPSTREAM`：默认 `https://zhxy.ylzy.edu.cn`；
- `PORT`：默认 8787。

客户端会请求后端 `/uis/oauth2/token` 和 `/dianda/...`，代理只转发这两个路径。
生产部署建议加 HTTPS、访问日志脱敏、按用户/IP 限流；不要把 `AUTH_BASIC_U` 写进客户端或仓库。
