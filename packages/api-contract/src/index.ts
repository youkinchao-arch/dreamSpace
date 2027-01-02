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
  mutation?: { requestId: string; expectedRevision: number; expectedVersion: number };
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
export interface AdminInspirationRow extends ImageSettingsRow, ImageFileInfo, AcceptedVideoSpec {
  id: string; asset_id: string; author: string; title: string; public_prompt: string;
  aspect_ratio: string | null; resolution: string | null; image_count: number | null;
  byte_size?: number | null; published_at: string | null; image_url?: string;
  publish_status: 'draft' | 'published' | 'off_shelf';
}
/** Immutable acceptance fields; null for tasks with no trustworthy model snapshot. */
export type VideoMode = 'text' | 'single' | 'first';
// Read-only label for an order that used optional material, not a tariff mode.
export type VideoDisplayMode = VideoMode | 'materials';
export type VideoUnit = 'second' | 'clip';
export type VideoStage = 'queued' | 'submitting' | 'polling' | 'saving' | 'manual' | 'reviewing' | 'approved' | 'rejected' | 'failed';
export interface AcceptedVideoSpec {
  media_type?: 'image'|'video'; video_model_name?: string|null; video_publication_id?:string|null;
  video_publication_version?:number|null; video_mode?:VideoDisplayMode|null; video_unit?:VideoUnit|null;
  video_unit_points?:number|null;video_promotion?:boolean|null;clip_count?:number|null;duration_seconds?:number|null;
}
export interface AcceptedImageSpec extends AcceptedVideoSpec {
  reference_count?: number;
  image_model_name?: string | null; image_publication_id?: string | null; image_publication_version?: number | null;
  requested_size?: string | null; image_mode?: 'text' | 'reference' | null; image_price_source?: 'system' | 'independent' | null;
  image_price_revision?: string | null; image_price_spec?: string | null; image_unit_points?: number | null; image_promotion?: boolean | null;
}
export interface AdminGenerationTaskRow extends ImageSettingsRow, AcceptedImageSpec {
  video_stage?:VideoStage|null;video_issue?:string|null;video_updated_at?:string|null;
  submitted_at?:string|null;last_polled_at?:string|null;result_expires_at?:string|null;channel_ref?:string|null;
  poll_count?:number;storage_attempts?:number;video_attempt?:number;can_poll?:boolean;can_save?:boolean;actual_clip_count?:number;
  reconciliation_deadline?: string | null; reconciliation_due?: boolean;
  download_state?: 'received' | 'waiting' | 'queued' | 'fetching' | 'downloaded' | 'expired' | null;
  download_auto_tries?: number | null; download_manual_tries?: number | null;
  download_revision?: number | null; download_next_at?: string | null; can_retry_download?: boolean;
  per_image?:boolean; unit_states?:string|null;
  reconciliation_issue?: 'storage' | 'assets' | 'ledger' | 'unit' | null;
  reconciliation_resolution?: 'invalid_html' | 'timeout' | 'manual' | 'recovered' | null;
  reconciliation_operator?: string | null; reconciliation_reason?: string | null;
  reconciliation_resolved_at?: string | null; released_points?: number | null;
  has_reference_image?: boolean;
  is_private?: boolean; deleted_at?: string | null;
  id: string; user_id: string; prompt?: string; aspect_ratio: string; resolution: string;
  image_count: number|null; status: GenerationReviewStatus; created_at: string; updated_at: string; failure_reason?: string | null;
  operator_email?: string | null; user_nickname?: string | null; duration_ms?: number; reserved_points?: number; charged_points?: number;
  actual_image_count?: number; publishable_image_count?: number; publishable_asset_count?: number; actual_model_id?: string | null; actual_provider_code?: string | null;
  actual_node_role?: 'primary' | 'backup' | null; attempt_count?: number;
}
export interface AdminGenerationAttemptRow {
  image_publication_version?: number | null;
  attempt_no: number; unit_index?:number|null; node_role: 'primary' | 'backup'; provider_code: string; provider_model_id: string;
  response_status: number | null; error_type: string | null; error_message: string | null;
  duration_ms: number | null; created_at: string; requested_image_count: string | null; failover_reason: string | null; upstream_request_id?: string | null; upstream_image_count?: number | null; lifecycle_state?: 'started' | 'unknown' | 'response_received' | 'assets_persisting' | 'assets_persisted' | 'failed'; persistence_error?: string | null;
}
export interface AdminModelConfigurationAuditRow {
  id: string; model_code: string; changed_by: string | null; before_state: string | Record<string, unknown> | null;
  after_state: string | Record<string, unknown>; created_at: string;
}
export interface VideoEvent {
  stage:VideoStage;action:string;role:'primary'|'backup';version:number;created_at:string;
  actor:string;reason?:string|null;evidence?:string|null;
}
export interface VideoReconciliationInput {
  action:'poll'|'save'|'confirm_failed'; userId:string; points:number; expectedUpdate:string; reason:string;evidence?:string;
}
export interface AdminGenerationAssetRow extends ImageFileInfo {
  media_type?:'image'|'video'; duration_ms?:number|null;
  byte_size?: number | null;
  id: string; task_id: string; asset_index: number; object_key: string|null; storage_deleted_at?: string | null;
  review_status: 'pending' | 'approved' | 'rejected'; reviewed_at: string | null; expires_at: string | null;
  inspiration_publish_status?: 'draft' | 'published' | 'off_shelf' | null;
}
export interface AdminReviewAssetResponse {
  id: string; task_id: string; asset_index: number; review_status: 'pending' | 'approved' | 'rejected'; reviewed_at: string | null;
}
export interface AdminDashboardSummary {
  revenue_cents: number; charged_points: number; success_images: number; success_clips?:number; video_seconds?:number; queued_tasks: number; redemptions: number;
  running_tasks?: number; reviewing_tasks?: number; reconciliation_tasks?: number;
}
export interface AdminDashboardResult {
  from: string; to: string; actualFrom?: string; actualTo?: string; computedAt?: string;
  comparisonFrom?: string; comparisonTo?: string; previousSummary?: AdminDashboardSummary;
  eventBasis?: string; timezone?: string; summary: AdminDashboardSummary;
  userRanking: Array<{ user_id: string; email: string | null; nickname?: string | null; success_images: number; success_clips?:number; video_seconds?:number; charged_points: number }>;
  dailyTrend: Array<{ trend_day: string; success_images: number; success_clips?:number; video_seconds?:number; charged_points?: number; revenue_cents?: number }>;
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
  mediaType?: 'image'|'video'; durationSeconds?: number|null; videoMode?: VideoDisplayMode|null; byteSize?: number|null;
  modelId?: string | null; modelName?: string | null; taskChargedPoints?: number | null;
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
  modelId?: string | null; modelName?: string | null;
  id: string; title: string; publicPrompt: string;
  aspectRatio: string | null; resolution: string | null; imageCount: number | null;
  publishedAt: string; imageUrl: string;
}
export interface PublicAuthorWork extends PublicWorkFields, ArtworkTags { category: string }
export interface PublicAuthorWorksPage { items: PublicAuthorWork[]; nextCursor: string | null; total: number }
/** Existing feed keeps snake_case; author_id is the original task owner, never the publisher. */
export interface UserInspiration extends ImageSettingsRow, ImageFileInfo {
  model_id?: string | null; model_name?: string | null;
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
  selectedAspectRatio?: string; ratioSource?: 'selection'|'prompt'|'first_reference'|'default';
  size: string; quality: GptImage2Quality | null; outputFormat: GptImage2OutputFormat | null;
  outputCompression: number | null; background: GptImage2Background | null;
}
export interface ImageReferenceLimits {
  min: 1; max: number; maxBytes: number; maxTotalBytes: number; formats: string[];
  maxPixels: number; maxSide: number | null; maxAspectRatio: number | null;
}
export interface ImageGenerationMode {
  execution:'batch'|'sequential'; id: 'text'|'reference'; aspectRatios: string[]; resolutions: ('1K'|'2K'|'4K')[]; imageCounts: number[];
  qualities: GptImage2Quality[]; outputFormats: GptImage2OutputFormat[]; backgrounds: GptImage2Background[];
  compressionFormats: ('jpeg'|'webp')[]; reference: ImageReferenceLimits|null;
}
export interface ImagePresetCapability {
  adapter: 'gpt_image_26'|'gpt_image_26_quality'|'gpt_image_25'|'gpt_image_25_quality'|'gpt_image_2_standard'|'gpt_image_2_quality'|'qwen_image_3'|'gemini_banana'|'gemini_banana_pro'|'gemini_banana_lite';
  model: string; protocol: 'openai_images'|'bailian_images'|'gemini_images'; maxReferences: 1|3|10|14; maxTotalMb: 10|14|30|40;
  timeoutMs: 300000|600000; paths: string[]; options: Record<string,string[]>; fixedFormat: 'PNG'|null;
  sizes: Record<string,Record<string,string>>;
}
export type ReferenceSelection =
  | {referenceObjectKey?: string | null; referenceObjectKeys?: never}
  | {referenceObjectKey?: never; referenceObjectKeys: string[]};
interface ImageSettings {
  prompt: string; aspectRatio: string; imageCount: number;
  quality?: GptImage2Quality;
  outputFormat?: GptImage2OutputFormat; outputCompression?: number | null; background?: GptImage2Background;
}
export type ImageQuoteInput = ImageSettings & ReferenceSelection & {
  modelId: string; modelVersion: string; mode: 'text' | 'reference'; resolution: '1K' | '2K' | '4K';
};
export type ImageTaskRequest = {
  sessionId?: string | null; privateContent?: boolean; sourceTaskId?: string | null; tagIds?: string[];
} & ((ImageQuoteInput & {quoteId: string; pricingVersion?: never}) | (ImageSettings & {
  modelId?: never; modelVersion?: never; mode?: never; quoteId?: never;
  resolution: '2K' | '4K'; referenceObjectKey?: string | null; referenceObjectKeys?: never; pricingVersion?: string | null;
}));
export interface ImageQuote {
  quoteId: string | null; modelVersion: string; expiresAt: string;
  selectedAspectRatio: string; aspectRatio: string; ratioSource: 'selection'|'prompt'|'first_reference'|'default';
  ratioFromPrompt: boolean; ratioNotice: string | null; referenceCount: number;
  resolution: string; imageParameters: GenerationImageParameters; missing: string[];
  price: {mode: 'text'|'reference'; source: 'system'|'independent'; revision: string; spec: string;
    points: number; count: number; total: number; promotion: boolean};
}

export type VideoRatio = '16:9' | '9:16';
export type VideoResolution = '720p' | '1080p';
export type VideoDuration = 4|5|6|7|8|9|10|11|12|13|14|15|16|17|18|19|20|21|22|23|24|25|26|27|28|29|30;
export type VideoMaterial = { kind: 'image'|'video' } & (
  {uploadId:string; url?:never} | {url:string; uploadId?:never}
);
export interface VideoMaterialUpload {uploadId:string; kind:'image'|'video'; size:number; expiresAt:string}
export interface VideoModel {
  id: string; version: string; name: string; englishName: string|null;
  description: string|null; englishDescription: string|null; modes: VideoMode[];
  maxReferences: 0|1; startingPoints: number; defaultModel: boolean;
}
export interface VideoModelPage {
  revision: number; defaultId: string|null; ready: boolean; items: VideoModel[]; total: number;
}
export interface VideoGenerationMode {
  materials: null | {maxImages:number; maxVideos:number};
  uploadEnabled: boolean;
  id: VideoMode; aspectRatios: VideoRatio[]; resolutions: VideoResolution[]; durations: VideoDuration[];
  reference: null | {role:'image'|'first'; formats:('JPEG'|'PNG')[]; maxBytes:number; maxPixels:number; ratios:VideoRatio[]};
}
export interface VideoModelOptions { model: VideoModel; modes: VideoGenerationMode[] }
export interface VideoParameters {
  materials?: {images:number; videos:number};
  mode: VideoMode; role: 'first'|'image'|null; durationSeconds: VideoDuration;
  unit: VideoUnit; points: number; total: number; spec: string; promotion: boolean;
}
interface VideoSelection {
  mediaType: 'video'; modelId: string; modelVersion: string;
  aspectRatio: VideoRatio; resolution: VideoResolution; durationSeconds: VideoDuration;
}
export type VideoQuoteInput = VideoSelection & { prompt?: string|null } & (
  {mode:'text'; referenceObjectKey?: null; materials?:VideoMaterial[]} | {mode:'single'|'first'; referenceObjectKey?:string|null}
);
export type VideoTaskRequest = VideoSelection & { prompt:string; quoteId:string; sessionId?:string|null;
  privateContent?:boolean|null; sourceTaskId?:string|null } & (
  {mode:'text'; referenceObjectKey?:null; materialKey?:string|null} | {mode:'single'|'first'; referenceObjectKey:string}
);
export interface VideoQuote {
  materialKey: string|null;
  quoteId: string|null; expiresAt: string; modelVersion: string; aspectRatio: VideoRatio;
  resolution: VideoResolution; videoParameters: VideoParameters; missing: string[];
}
export type GenerationTaskRequest = ImageTaskRequest | VideoTaskRequest;
