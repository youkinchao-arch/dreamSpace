export const ERROR_CODES = [
  'INVALID_REQUEST', 'UNAUTHORIZED', 'FORBIDDEN', 'NOT_FOUND',
  'CONFLICT', 'PRICING_CHANGED', 'REFERENCE_IMAGE_UNAVAILABLE', 'RATE_LIMITED', 'UPSTREAM_UNAVAILABLE', 'INTERNAL_ERROR',
] as const;

export type ErrorCode = (typeof ERROR_CODES)[number];
export interface ApiError { code: ErrorCode; message: string; requestId: string }
export interface HealthResponse { status: 'UP' | 'DOWN'; groups?: string[] }

export type PricingType = 'image' | 'video';
export interface PricingSettingsInput {
  version:number; standard2k:number|null; standard4k:number|null; promo2k:number|null; promo4k:number|null;
  standardPerSecond:number|null; promoPerSecond:number|null; promoStartsAt:string|null; promoEndsAt:string|null;
}
export interface PricingSettings extends PricingSettingsInput {
  type:PricingType; unit:'image'|'second'; billingAvailable:boolean; effectivePoints:Record<string,number>;
  status:'unconfigured'|'standard'|'scheduled'|'promotion'; updatedBy:string; updatedAt:string|null;
}

/** A custom tag model may be saved, but cannot run a probe or automatic analysis. */
export type AiTagProtocol = 'openai_chat' | 'openai_responses' | 'custom';

/** Storage enum, not a guarantee that the corresponding provider adapter is operational. */
export type ModelProtocol = 'openai_images' | 'xai_images' | 'custom';
export interface ModelProviderRequest { code: string; name: string; protocol: ModelProtocol }
export interface ModelNodeRequest {
  nodeName: string;
  protocol: ModelProtocol;
  baseUrl: string;
  /** Write-only. Omit/blank to retain only when provider, protocol and URL are unchanged. */
  apiKey?: string | null;
  /** Milliseconds, not the seconds displayed in the Demo. Defaults to 30000. */
  timeoutMs?: number | null;
  maxRetries?: number | null;
}
export interface ModelConfigurationRequest {
  /** Existing code is the URL path; this is the editable target code. */
  code?: string;
  provider: ModelProviderRequest;
  displayName: string;
  providerModelId: string;
  referenceImage: boolean;
  enabled: boolean;
  primary: ModelNodeRequest;
  backup: ModelNodeRequest;
}
export interface ModelSavedResponse { id: string; code: string }
export interface ModelConfigurationError {
  code: 'MODEL_CONFIGURATION_ERROR' | 'MODEL_CONFIGURATION_UNAVAILABLE';
  message: string;
}
/** Row response of GET /api/admin/models; do not fill missing endpoints with Demo data. */
export interface AdminModelRow {
  model_id: string;
  provider_code: string;
  provider_name: string;
  model_code: string;
  display_name: string;
  provider_model_id: string;
  capabilities: string;
  model_status: 'active' | 'disabled';
  endpoint_id: string | null;
  role: 'primary' | 'backup' | null;
  node_name: string | null;
  protocol: ModelProtocol | null;
  base_url: string | null;
  timeout_ms: number | null;
  max_retries: number | null;
  health_status: string | null;
  enabled: boolean | null;
  credential_configured: boolean;
}

export type GenerationReviewStatus = 'queued' | 'running' | 'reviewing' | 'reconciliation_required' | 'succeeded' | 'partially_succeeded' | 'rejected' | 'failed' | 'cancelled';
export interface ImageSettingsRow {
  quality?: GptImage2Quality | null; output_format?: GptImage2OutputFormat | null;
}
export interface ImageFileInfo {
  pixel_width?: number | null; pixel_height?: number | null; content_type?: string | null;
}
export interface AdminInspirationRow extends ImageSettingsRow, ImageFileInfo {
  id: string; asset_id: string; author: string; title: string; public_prompt: string;
  aspect_ratio: string | null; resolution: string | null; image_count: number | null;
  byte_size?: number | null; published_at: string | null; image_url?: string;
  publish_status: 'draft' | 'published' | 'off_shelf';
}
export interface AdminGenerationTaskRow extends ImageSettingsRow {
  reconciliation_deadline?: string | null; reconciliation_due?: boolean;
  reconciliation_issue?: 'storage' | 'assets' | 'ledger' | null;
  reconciliation_resolution?: 'invalid_html' | 'timeout' | 'manual' | 'recovered' | null;
  reconciliation_operator?: string | null; reconciliation_reason?: string | null;
  reconciliation_resolved_at?: string | null; released_points?: number | null;
  has_reference_image?: boolean;
  is_private?: boolean; deleted_at?: string | null;
  id: string; user_id: string; prompt?: string; aspect_ratio: string; resolution: string;
  image_count: number; status: GenerationReviewStatus; created_at: string; updated_at: string; failure_reason?: string | null;
  operator_email?: string | null; user_nickname?: string | null; duration_ms?: number; reserved_points?: number; charged_points?: number;
  actual_image_count?: number; publishable_image_count?: number; actual_model_id?: string | null; actual_provider_code?: string | null;
  actual_node_role?: 'primary' | 'backup' | null; attempt_count?: number;
}
export interface AdminGenerationAttemptRow {
  attempt_no: number; node_role: 'primary' | 'backup'; provider_code: string; provider_model_id: string;
  response_status: number | null; error_type: string | null; error_message: string | null;
  duration_ms: number | null; created_at: string; requested_image_count: string | null; failover_reason: string | null; upstream_request_id?: string | null; upstream_image_count?: number | null; lifecycle_state?: 'started' | 'unknown' | 'response_received' | 'assets_persisting' | 'assets_persisted' | 'failed'; persistence_error?: string | null;
}
export interface AdminModelConfigurationAuditRow {
  id: string; model_code: string; changed_by: string | null; before_state: string | Record<string, unknown> | null;
  after_state: string | Record<string, unknown>; created_at: string;
}
export interface AdminGenerationAssetRow extends ImageFileInfo {
  byte_size?: number | null;
  id: string; task_id: string; asset_index: number; object_key: string; storage_deleted_at?: string | null;
  review_status: 'pending' | 'approved' | 'rejected'; reviewed_at: string | null; expires_at: string | null;
  inspiration_publish_status?: 'draft' | 'published' | 'off_shelf' | null;
}
export interface AdminReviewAssetResponse {
  id: string; task_id: string; asset_index: number; review_status: 'pending' | 'approved' | 'rejected'; reviewed_at: string | null;
}
export interface AdminDashboardSummary {
  revenue_cents: number; charged_points: number; success_images: number; queued_tasks: number; redemptions: number;
  running_tasks?: number; reviewing_tasks?: number; reconciliation_tasks?: number;
}
export interface AdminDashboardResult {
  from: string; to: string; actualFrom?: string; actualTo?: string; computedAt?: string;
  comparisonFrom?: string; comparisonTo?: string; previousSummary?: AdminDashboardSummary;
  eventBasis?: string; timezone?: string; summary: AdminDashboardSummary;
  userRanking: Array<{ user_id: string; email: string | null; nickname?: string | null; success_images: number; charged_points: number }>;
  dailyTrend: Array<{ trend_day: string; success_images: number; charged_points?: number; revenue_cents?: number }>;
}
export interface AdminMonitorInstances {
  status: 'available' | 'unavailable'; observedAt: string; freshnessSeconds: number;
  instances: Array<{instance_id:string;observed_at:string;status:'current'|'stale'|'unknown';age_seconds:number|null;uptime_ms:number|null;heap_used_bytes:number|null;heap_max_bytes:number|null;non_heap_used_bytes:number|null;non_heap_committed_bytes:number|null;thread_count:number|null;gc_collection_count:number|null;gc_collection_time_ms:number|null;loaded_class_count:number|null;process_cpu_load:number|null}>;
}

/** GET /api/user/auth/profile: owner-only. Never expose this as a public author. */
export interface UserPrivateProfile {
  userId: string; email: string | null; status: string; createdAt: string;
  availablePoints: number; frozenPoints: number; avatarAvailable: boolean;
  nickname: string; biography: string;
}
export interface UserIdentityRequest { nickname: string; biography: string }
export interface WorkImageInfo {
  quality?: GptImage2Quality | null; outputFormat?: GptImage2OutputFormat | null;
  pixelWidth?: number | null; pixelHeight?: number | null; contentType?: string | null;
}
export interface ArtworkTags { tags: PublicInspirationTag[]; aiTags: string[] }
export interface OwnCreation extends WorkImageInfo, ArtworkTags {
  assetId: string; taskId: string; sessionId: string | null; assetIndex: number;
  title: string; prompt: string; aspectRatio: string; resolution: string; imageCount: number;
  createdAt: string; privateContent: boolean; published: boolean; imageUrl: string;
}
export interface OwnCreationsPage { items: OwnCreation[]; nextCursor: string | null; total: number; timeFiltered: boolean }
interface WechatLoginBase {
  version: number;
  enabled: boolean;
  websiteAppId: string;
  serviceAppId: string;
}
export interface WechatLoginSettings extends WechatLoginBase {
  websiteSecretConfigured: boolean;
  serviceSecretConfigured: boolean;
  callbackUrl: string;
  updatedBy: string | null;
  updatedAt: string;
}
export interface WechatLoginInput extends WechatLoginBase {
  websiteSecret?: string;
  serviceSecret?: string;
}

export interface RewardRates { checkinPoints: number; invitePoints: number }
export interface RewardStatus extends RewardRates { businessDate: string; receivedToday: number; creditsRemaining: number }
export interface RewardInvitation { code: string; invitePoints: number }
export interface RewardSettingsInput extends RewardRates { version: number }
export interface RewardSettings extends RewardSettingsInput { updatedAt: string; updatedBy: string | null }

export interface UserCreditHistoryEntry {
  id: string; type: string; points: number; note: string | null; created_at: string;
  task_id: string | null; prompt: string | null; aspect_ratio: string | null; resolution: string | null; image_count: number | null;
}
export interface UserCreditHistoryPage { items: UserCreditHistoryEntry[]; nextCursor: string | null }

/** GET /api/user/weather/{cityId}. Temperatures are in Celsius. */
export interface CityWeather {
  temperature: number;
  symbol: string;
  forecastAt: string;
  updatedAt: string;
  stale: boolean;
}

/** Public projections. Only a published inspiration makes an owner's work public. */
export interface PublicAuthor {
  id: string; nickname: string; biography: string; avatarUrl: string | null; publishedCount: number; followerCount: number; followingCount: number;
}
export interface PublicInspirationTag { id: string; slug: string; name: string }
export type InspirationTagSuggestion = PublicInspirationTag | { source: 'ai'; name: string }
export interface PublicWorkFields extends WorkImageInfo {
  id: string; title: string; publicPrompt: string;
  aspectRatio: string | null; resolution: string | null; imageCount: number | null;
  publishedAt: string; imageUrl: string;
}
export interface PublicAuthorWork extends PublicWorkFields, ArtworkTags { category: string }
export interface PublicAuthorWorksPage { items: PublicAuthorWork[]; nextCursor: string | null; total: number }
/** Existing feed keeps snake_case; author_id is the original task owner, never the publisher. */
export interface UserInspiration extends ImageSettingsRow, ImageFileInfo {
  id: string; title: string; public_prompt: string; image_url: string;
  aspect_ratio: string | null; resolution: string | null; image_count: number | null; published_at: string | null;
  author_id: string; author_nickname: string; author_avatar_url: string | null; like_count: number; favorite_count: number;
}
export interface DiscoveryInspiration extends UserInspiration { category: string; tags: PublicInspirationTag[]; ai_tags: string[] }
export interface InspirationPage { items: DiscoveryInspiration[]; nextCursor: string | null }
export interface SocialStatus { inspirationId: string; likeCount: number; favoriteCount: number; liked: boolean; favorited: boolean }
export interface FollowStatus { authorId: string; followerCount: number; followingCount: number; following: boolean }
export interface SavedWork extends PublicWorkFields, ArtworkTags { authorId: string; authorNickname: string; authorAvatarUrl: string | null; likeCount: number; favoriteCount: number; liked: boolean; favorited: boolean }
export interface SavedPage { items: SavedWork[]; nextCursor: string | null; total: number }
export interface FollowedAuthor { id: string; nickname: string; biography: string; avatarUrl: string | null; followedAt: string }
export interface FollowPage { items: FollowedAuthor[]; nextCursor: string | null }

export type GptImage2Quality = 'auto' | 'low' | 'medium' | 'high';
export type GptImage2OutputFormat = 'png' | 'jpeg' | 'webp';
export type GptImage2Background = 'auto' | 'opaque' | 'transparent';
export interface GenerationReferenceImage {
  referenceObjectKey: string; contentType: 'image/png' | 'image/jpeg' | 'image/webp';
  width: number; height: number; byteSize: number;
}
export interface GenerationImageParameters {
  size: string; quality: GptImage2Quality; outputFormat: GptImage2OutputFormat;
  outputCompression: number | null; background: GptImage2Background;
}
export interface GenerationTaskRequest {
  prompt: string; aspectRatio: string; resolution: '2K' | '4K'; imageCount: number;
  referenceObjectKey?: string | null; sessionId?: string | null; pricingVersion?: string | null;
  privateContent?: boolean; sourceTaskId?: string | null; quality?: GptImage2Quality;
  outputFormat?: GptImage2OutputFormat; outputCompression?: number | null; background?: GptImage2Background;
}
