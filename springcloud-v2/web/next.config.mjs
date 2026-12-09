import path from "node:path";
import { fileURLToPath } from "node:url";

const projectRoot = path.dirname(fileURLToPath(import.meta.url));

/** @type {import('next').NextConfig} */
const nextConfig = {
  // 生产镜像只拷贝 standalone 产物，减小运行体积
  output: "standalone",
  // 仓库根目录存在其他 package.json，显式固定追踪根，保证 server.js 位于 standalone 根目录
  experimental: {
    outputFileTracingRoot: projectRoot,
  },
};

export default nextConfig;
