package com.vgt.moviemax.tv

import com.google.gson.annotations.SerializedName

data class HomeResponse(
    @SerializedName("operatingList") val operatingList: List<OperatingItem>?
)

data class OperatingItem(
    @SerializedName("type") val type: String?,
    @SerializedName("title") val title: String?,
    @SerializedName("subjects") val subjects: List<Subject>?,
    @SerializedName("banner") val banner: Banner?
)

data class Banner(
    @SerializedName("items") val items: List<BannerItem>?
)

data class BannerItem(
    @SerializedName("title") val title: String?,
    @SerializedName("subjectId") val subjectId: String?,
    @SerializedName("detailPath") val detailPath: String?,
    @SerializedName("subject") val subject: Subject?,
    @SerializedName("image") val image: Image?
)

data class Subject(
    @SerializedName("subjectId") val subjectId: String?,
    @SerializedName("tmdbId") val tmdbId: Int?,
    @SerializedName("subjectType") val subjectType: Int?,
    @SerializedName("title") val title: String?,
    @SerializedName("description") val description: String?,
    @SerializedName("cover") val cover: Image?,
    @SerializedName("genre") val genre: List<String>?,
    @SerializedName("detailPath") val detailPath: String?,
    @SerializedName("releaseDate") val releaseDate: String?,
    @SerializedName("duration") val duration: Int?,
    @SerializedName("durationSeconds") val durationSeconds: Int?,
    @SerializedName("imdbRate") val imdbRate: Double?,
    @SerializedName("imdbRatingValue") val imdbRatingValue: Double?,
    @SerializedName("countryName") val countryName: String?
)

data class Image(
    @SerializedName("url") val url: String?
)

data class DetailsResponse(
    @SerializedName("resData") val resData: DetailsResData?
)

data class DetailsResData(
    @SerializedName("subject") val subject: DetailsSubject?,
    @SerializedName("metadata") val metadata: DetailsMetadata?,
    @SerializedName("resource") val resource: Resource?,
    @SerializedName("stars") val stars: List<CastMember>?
)

data class CastMember(
    @SerializedName("staffId") val staffId: String?,
    @SerializedName("name") val name: String?,
    @SerializedName("character") val character: String?
)

data class DetailsMetadata(
    @SerializedName("description") val description: String?,
    @SerializedName("image") val image: String?,
    @SerializedName("title") val title: String?
)

data class DetailsSubject(
    @SerializedName("subjectId") val subjectId: String?,
    @SerializedName("tmdbId") val tmdbId: Int?,
    @SerializedName("subjectType") val subjectType: Int?,
    @SerializedName("title") val title: String?,
    @SerializedName("description") val description: String?,
    @SerializedName("cover") val cover: Image?,
    @SerializedName("genre") val genre: List<String>?,
    @SerializedName("detailPath") val detailPath: String?,
    @SerializedName("releaseDate") val releaseDate: String?,
    @SerializedName("duration") val duration: Int?,
    @SerializedName("durationSeconds") val durationSeconds: Int?,
    @SerializedName("imdbRatingValue") val imdbRatingValue: Double?,
    @SerializedName("imdbRate") val imdbRate: Double?,
    @SerializedName("countryName") val countryName: String?,
    @SerializedName("trailer") val trailer: Trailer?,
    @SerializedName("backdrop") val backdrop: Image?,
    @SerializedName("logo") val logo: Image?,
    @SerializedName("tagline") val tagline: String?
)

data class FilterResponse(
    @SerializedName("pager") val pager: SearchPager?,
    @SerializedName("items") val items: List<Subject>?
)

data class SearchResponse(
    @SerializedName("pager") val pager: SearchPager?,
    @SerializedName("items") val items: List<Subject>?
)

data class SuggestResponse(
    @SerializedName("items") val items: List<SuggestItem>?,
    @SerializedName("keyword") val keyword: String?,
    @SerializedName("ops") val ops: String?,
)

data class SuggestItem(
    @SerializedName("type") val type: Int?,
    @SerializedName("word") val word: String?,
)

data class PopularSearchItem(
    @SerializedName("title") val title: String?,
)

data class SearchPager(
    @SerializedName("hasMore") val hasMore: Boolean?,
    @SerializedName("nextPage") val nextPage: Int?,
    @SerializedName("page") val page: Int?,
    @SerializedName("perPage") val perPage: Int?,
    @SerializedName("totalCount") val totalCount: Int?
)

data class Trailer(
    @SerializedName("videoAddress") val videoAddress: VideoAddress?
)

data class VideoAddress(
    @SerializedName("url") val url: String?
)

data class Resource(
    @SerializedName("seasons") val seasons: List<ResourceSeason>?
)

data class ResourceSeason(
    @SerializedName("se") val season: Int?,
    @SerializedName("maxEp") val episodeCount: Int?,
    @SerializedName("episodes") val episodes: List<ResourceEpisode>?
)

data class ResourceEpisode(
    @SerializedName("episode") val episode: Int?,
    @SerializedName("name") val name: String?,
    @SerializedName("overview") val overview: String?,
    @SerializedName("still") val still: Image?,
    @SerializedName("stillUrl") val stillUrl: String?
)

data class MediaFilesResponse(
    @SerializedName("downloads") val downloads: List<VideoSource>?,
    @SerializedName("captions") val captions: List<CaptionSource>?
)

data class VideoSource(
    @SerializedName("url") val url: String?,
    @SerializedName("download_url") val downloadUrl: String?,
    @SerializedName("resolution") val resolution: String?,
    @SerializedName("size") val size: Long?,
    @SerializedName("is_m3u8") val isM3u8: Boolean?,
    @SerializedName("format") val format: String?,
    @SerializedName("headers") val headers: Map<String, String>?
)

data class CaptionSource(
    @SerializedName("url") val url: String?,
    @SerializedName("lan") val language: String?,
    @SerializedName("lanName") val languageName: String?
)

data class LiveMatchResponse(
    @SerializedName("id") val id: String?,
    @SerializedName("title") val title: String?,
    @SerializedName("time") val time: String?,
    @SerializedName("scheduled_time") val scheduledTime: String?,
    @SerializedName("league") val league: String?,
    @SerializedName("thumbnail") val thumbnail: String?,
    @SerializedName("stream_url") val streamUrl: String?,
    @SerializedName("referrer") val referrer: String?,
    @SerializedName("origin") val origin: String?,
    @SerializedName("user_agent") val userAgent: String?,
    @SerializedName("cookie") val cookie: String?
)
