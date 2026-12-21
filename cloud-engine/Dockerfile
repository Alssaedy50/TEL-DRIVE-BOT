FROM node:24-slim

# Install ffmpeg and python3/yt-dlp for social media resolution & fast stream-copy muxing
RUN apt-get update && apt-get install -y --no-install-recommends \
    ffmpeg \
    python3 \
    python3-pip \
    ca-certificates \
    curl \
    && pip3 install --no-cache-dir --break-system-packages yt-dlp \
    && apt-get clean \
    && rm -rf /var/lib/apt/lists/*

# Run as non-root user (compatible with Hugging Face Spaces UID 1000)
RUN useradd -m -u 1000 appuser
WORKDIR /app

COPY package.json ./
RUN npm install --no-audit --no-fund

COPY tsconfig.json ./
COPY src ./src

RUN npm run build && npm prune --omit=dev && chown -R appuser:appuser /app

USER appuser

ENV NODE_ENV=production
ENV PORT=7860

EXPOSE 7860

CMD ["node", "dist/server.js"]
