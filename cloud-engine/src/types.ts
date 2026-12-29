export type JobDestination = 'drive' | 'telegram';
export type JobSource = 'telegram_file' | 'telegram_merge_pdf' | 'telegram_merge_zip' | 'media_url' | 'drive_file';
export type JobStatus = 'queued' | 'running' | 'paused' | 'completed' | 'failed' | 'cancelled';
export type MediaQuality = 'best' | '1080' | '720' | '480' | '360' | 'audio' | 'audio_mp3' | 'audio_low';

export interface UserSettings {
  defaultFolderId: string | null;
  defaultFolderName: string;
  defaultDestination: JobDestination;
  defaultQuality: MediaQuality;
  autoCategorize: boolean;
  skipDuplicates: boolean;
}

export const DEFAULT_USER_SETTINGS: UserSettings = {
  defaultFolderId: null,
  defaultFolderName: 'ملفات تليجرام',
  defaultDestination: 'drive',
  defaultQuality: '720',
  autoCategorize: true,
  skipDuplicates: true,
};

export interface UserAccount {
  uid: string;
  email: string;
  displayName: string;
  isAdmin: boolean;
  driveLinked: boolean;
  driveRefreshTokenEnc?: string | null;
  driveAccessTokenEnc?: string | null;
  driveAccessTokenExpiresAt?: number | null;
  telegramChatId?: number | null;
  telegramUsername?: string | null;
  fcmToken?: string | null;
  settings: UserSettings;
  createdAt: number;
  updatedAt: number;
}

export interface TransferJob {
  id: string;
  uid: string;
  source: JobSource;
  destination: JobDestination;
  lane: 'light' | 'heavy';
  status: JobStatus;
  fileName: string;
  mimeType: string;
  totalBytes: number;
  bytesTransferred: number;
  speedBps: number;
  queuePosition: number;

  // Source metadata
  telegramChatId?: number | null;
  telegramMessageId?: number | null;
  telegramFileId?: string | null;
  mergeItems?: Array<{
    telegramFileId?: string | null;
    telegramMessageId?: number | null;
    fileName: string;
    mimeType?: string;
    fileSize?: number;
  }>;
  botStatusMessageId?: number | null;
  mediaUrl?: string | null;
  quality?: MediaQuality;

  // Resumable checkpoint for > 1 GB files
  driveFolderId?: string | null;
  driveFolderName?: string | null;
  driveResumableUri?: string | null;
  driveFileId?: string | null;
  driveWebViewLink?: string | null;
  explicitFolder?: boolean;
  retryCount?: number;

  errorMessageAr?: string | null;
  createdAt: number;
  updatedAt: number;
}

export interface MediaFormatOption {
  id: string;
  labelAr: string;
  quality: MediaQuality;
  ext: string;
  estimatedBytes: number;
  isAudioOnly: boolean;
}

export interface MediaInspectResult {
  title: string;
  platformAr: string;
  durationSec: number;
  thumbnailUrl: string | null;
  formats: MediaFormatOption[];
}
