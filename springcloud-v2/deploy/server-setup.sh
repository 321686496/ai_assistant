#!/usr/bin/env bash
# 服务器初始化脚本：修复 CentOS 8 软件源、安装 Docker/Git、配置镜像加速与交换分区
# 仅适用于 CentOS 8.x，可重复执行
set -euo pipefail

echo "[setup] 1/5 修复 CentOS 8 软件源（官方源已 EOL，切换阿里云 Vault）"
mkdir -p /etc/yum.repos.d/backup
for f in /etc/yum.repos.d/CentOS-*.repo; do
  [[ -e "$f" ]] || continue
  mv "$f" /etc/yum.repos.d/backup/ 2>/dev/null || true
done
cat > /etc/yum.repos.d/aliyun-vault.repo <<'EOF'
[baseos]
name=CentOS-8.4.2105-BaseOS
baseurl=https://mirrors.aliyun.com/centos-vault/8.4.2105/BaseOS/$basearch/os/
gpgcheck=0
enabled=1

[appstream]
name=CentOS-8.4.2105-AppStream
baseurl=https://mirrors.aliyun.com/centos-vault/8.4.2105/AppStream/$basearch/os/
gpgcheck=0
enabled=1

[extras]
name=CentOS-8.4.2105-extras
baseurl=https://mirrors.aliyun.com/centos-vault/8.4.2105/extras/$basearch/os/
gpgcheck=0
enabled=1

[powertools]
name=CentOS-8.4.2105-PowerTools
baseurl=https://mirrors.aliyun.com/centos-vault/8.4.2105/PowerTools/$basearch/os/
gpgcheck=0
enabled=1
EOF
yum clean all >/dev/null 2>&1 || true
yum -y makecache

echo "[setup] 2/5 安装基础工具"
yum -y install git curl tar vim >/dev/null

echo "[setup] 3/5 安装 Docker 与 Compose 插件"
if ! command -v docker >/dev/null 2>&1; then
  curl -fsSL https://mirrors.aliyun.com/docker-ce/linux/centos/docker-ce.repo \
    | sed 's+download.docker.com+mirrors.aliyun.com/docker-ce+' > /etc/yum.repos.d/docker-ce.repo
  yum -y install docker-ce docker-ce-cli containerd.io docker-compose-plugin >/dev/null
fi
mkdir -p /etc/docker
cat > /etc/docker/daemon.json <<'EOF'
{
  "registry-mirrors": [
    "https://dockerproxy.net",
    "https://docker.m.daocloud.io",
    "https://docker.1ms.run"
  ],
  "log-driver": "json-file",
  "log-opts": { "max-size": "20m", "max-file": "3" }
}
EOF
systemctl enable docker >/dev/null 2>&1 || true
systemctl restart docker
sleep 3
docker version --format '{{.Server.Version}}'
docker compose version

echo "[setup] 4/5 配置 4G 交换分区（内存较小，避免构建期 OOM）"
if ! swapon --show | grep -q '/swapfile'; then
  if [[ ! -f /swapfile ]]; then
    fallocate -l 4G /swapfile || dd if=/dev/zero of=/swapfile bs=1M count=4096
    chmod 600 /swapfile
    mkswap /swapfile >/dev/null
  fi
  swapon /swapfile
  grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
sysctl -w vm.swappiness=20 >/dev/null
grep -q '^vm.swappiness' /etc/sysctl.conf || echo 'vm.swappiness=20' >> /etc/sysctl.conf

echo "[setup] 5/5 准备部署目录"
mkdir -p /opt/ai-interview-v2 /opt/ai-interview-v2/src
echo "[setup] 完成"
