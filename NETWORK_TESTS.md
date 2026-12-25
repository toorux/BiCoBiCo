# JVM 全量回归

两套源码均用 dev.ps1 构建。真机包包含独立测试目录里的音频与主题等改动，两组统计有重叠，不相加。

## 真机 Debug 测试包

60 类、571 项，失败、错误、跳过均为 0。

测试类 | 用例 | 失败 | 错误 | 跳过
---|---:|---:|---:|---:
ink.tooru.bicobico.AudioModeTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.AudioProcessingTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.ExampleUnitTest | 1 | 0 | 0 | 0
ink.tooru.bicobico.HomeCaptionTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.HomeRecommendationsTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.InputInteractionTest | 19 | 0 | 0 | 0
ink.tooru.bicobico.PlayerSizeTest | 22 | 0 | 0 | 0
ink.tooru.bicobico.VideoFormatTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.content.BodySelectionTest | 5 | 0 | 0 | 0
ink.tooru.bicobico.content.ClockPositionTest | 2 | 0 | 0 | 0
ink.tooru.bicobico.content.CoverPreviewTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.content.EmoteAndCardTest | 5 | 0 | 0 | 0
ink.tooru.bicobico.content.GestureWheelTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.content.HomeReturnTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.content.PanelSwipeTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.content.PhotoViewTest | 10 | 0 | 0 | 0
ink.tooru.bicobico.content.ThemeSettingsTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.content.TimelineReviewTest | 10 | 0 | 0 | 0
ink.tooru.bicobico.content.VideoTimeTest | 12 | 0 | 0 | 0
ink.tooru.bicobico.content.WebLinksTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.data.AccountIntegrationTest | 96 | 0 | 0 | 0
ink.tooru.bicobico.data.AccountTest | 8 | 0 | 0 | 0
ink.tooru.bicobico.data.CatalogTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.data.CommunitySourcesTest | 5 | 0 | 0 | 0
ink.tooru.bicobico.data.CommunityTest | 13 | 0 | 0 | 0
ink.tooru.bicobico.data.DiagnosticsTest | 7 | 0 | 0 | 0
ink.tooru.bicobico.data.DiscoveryTest | 11 | 0 | 0 | 0
ink.tooru.bicobico.data.FeedPreviewTest | 8 | 0 | 0 | 0
ink.tooru.bicobico.data.FeedTimelineTest | 11 | 0 | 0 | 0
ink.tooru.bicobico.data.InboxAndInputTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.data.InteractionR11Test | 8 | 0 | 0 | 0
ink.tooru.bicobico.data.InteractionTest | 14 | 0 | 0 | 0
ink.tooru.bicobico.data.ListPerformanceTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.data.MobileDanmakuTest | 5 | 0 | 0 | 0
ink.tooru.bicobico.data.MobileImTest | 5 | 0 | 0 | 0
ink.tooru.bicobico.data.MobileLeaseTest | 6 | 0 | 0 | 0
ink.tooru.bicobico.data.MobileRecommendationsTest | 7 | 0 | 0 | 0
ink.tooru.bicobico.data.PlaybackQualityTest | 7 | 0 | 0 | 0
ink.tooru.bicobico.data.PlayerSyncTest | 6 | 0 | 0 | 0
ink.tooru.bicobico.data.PrivateChatTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.data.ProfileFeedTest | 10 | 0 | 0 | 0
ink.tooru.bicobico.data.ProgressAndSpaceTest | 12 | 0 | 0 | 0
ink.tooru.bicobico.data.RecoveryTest | 14 | 0 | 0 | 0
ink.tooru.bicobico.data.SubtitlesTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.data.TimelineSettingsTest | 17 | 0 | 0 | 0
ink.tooru.bicobico.data.VideoTimelineTest | 19 | 0 | 0 | 0
ink.tooru.bicobico.data.ViewingHistoryTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.data.WatchQueueTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.data.WebRequestsTest | 28 | 0 | 0 | 0
ink.tooru.bicobico.platform.NetworkProbeTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.player.CdnPlaybackTest | 10 | 0 | 0 | 0
ink.tooru.bicobico.player.DepthBudgetTest | 7 | 0 | 0 | 0
ink.tooru.bicobico.player.DetailTimelineTest | 7 | 0 | 0 | 0
ink.tooru.bicobico.player.ManualCdnTest | 11 | 0 | 0 | 0
ink.tooru.bicobico.player.PlaybackInfoTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.player.StereoClockTest | 6 | 0 | 0 | 0
ink.tooru.bicobico.player.StereoPlaneTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.player.StereoTuningTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.player.TrackRoutesTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.player.ZipDepthTest | 2 | 0 | 0 | 0

## 提交分支

57 类、560 项，失败、错误、跳过均为 0。

测试类 | 用例 | 失败 | 错误 | 跳过
---|---:|---:|---:|---:
ink.tooru.bicobico.AudioModeTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.ExampleUnitTest | 1 | 0 | 0 | 0
ink.tooru.bicobico.HomeCaptionTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.HomeRecommendationsTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.InputInteractionTest | 19 | 0 | 0 | 0
ink.tooru.bicobico.PlayerSizeTest | 22 | 0 | 0 | 0
ink.tooru.bicobico.VideoFormatTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.content.BodySelectionTest | 5 | 0 | 0 | 0
ink.tooru.bicobico.content.CoverPreviewTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.content.EmoteAndCardTest | 5 | 0 | 0 | 0
ink.tooru.bicobico.content.GestureWheelTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.content.HomeReturnTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.content.PanelSwipeTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.content.PhotoViewTest | 10 | 0 | 0 | 0
ink.tooru.bicobico.content.TimelineReviewTest | 10 | 0 | 0 | 0
ink.tooru.bicobico.content.VideoTimeTest | 12 | 0 | 0 | 0
ink.tooru.bicobico.content.WebLinksTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.data.AccountIntegrationTest | 96 | 0 | 0 | 0
ink.tooru.bicobico.data.AccountTest | 8 | 0 | 0 | 0
ink.tooru.bicobico.data.CatalogTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.data.CommunitySourcesTest | 5 | 0 | 0 | 0
ink.tooru.bicobico.data.CommunityTest | 13 | 0 | 0 | 0
ink.tooru.bicobico.data.DiagnosticsTest | 7 | 0 | 0 | 0
ink.tooru.bicobico.data.DiscoveryTest | 11 | 0 | 0 | 0
ink.tooru.bicobico.data.FeedPreviewTest | 8 | 0 | 0 | 0
ink.tooru.bicobico.data.FeedTimelineTest | 11 | 0 | 0 | 0
ink.tooru.bicobico.data.InboxAndInputTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.data.InteractionR11Test | 8 | 0 | 0 | 0
ink.tooru.bicobico.data.InteractionTest | 12 | 0 | 0 | 0
ink.tooru.bicobico.data.ListPerformanceTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.data.MobileDanmakuTest | 5 | 0 | 0 | 0
ink.tooru.bicobico.data.MobileImTest | 5 | 0 | 0 | 0
ink.tooru.bicobico.data.MobileLeaseTest | 6 | 0 | 0 | 0
ink.tooru.bicobico.data.MobileRecommendationsTest | 7 | 0 | 0 | 0
ink.tooru.bicobico.data.PlaybackQualityTest | 7 | 0 | 0 | 0
ink.tooru.bicobico.data.PlayerSyncTest | 6 | 0 | 0 | 0
ink.tooru.bicobico.data.PrivateChatTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.data.ProfileFeedTest | 10 | 0 | 0 | 0
ink.tooru.bicobico.data.ProgressAndSpaceTest | 12 | 0 | 0 | 0
ink.tooru.bicobico.data.RecoveryTest | 14 | 0 | 0 | 0
ink.tooru.bicobico.data.SubtitlesTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.data.TimelineSettingsTest | 17 | 0 | 0 | 0
ink.tooru.bicobico.data.VideoTimelineTest | 19 | 0 | 0 | 0
ink.tooru.bicobico.data.ViewingHistoryTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.data.WatchQueueTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.data.WebRequestsTest | 28 | 0 | 0 | 0
ink.tooru.bicobico.platform.NetworkProbeTest | 9 | 0 | 0 | 0
ink.tooru.bicobico.player.CdnPlaybackTest | 10 | 0 | 0 | 0
ink.tooru.bicobico.player.DepthBudgetTest | 7 | 0 | 0 | 0
ink.tooru.bicobico.player.DetailTimelineTest | 7 | 0 | 0 | 0
ink.tooru.bicobico.player.ManualCdnTest | 11 | 0 | 0 | 0
ink.tooru.bicobico.player.PlaybackInfoTest | 4 | 0 | 0 | 0
ink.tooru.bicobico.player.StereoClockTest | 6 | 0 | 0 | 0
ink.tooru.bicobico.player.StereoPlaneTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.player.StereoTuningTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.player.TrackRoutesTest | 3 | 0 | 0 | 0
ink.tooru.bicobico.player.ZipDepthTest | 2 | 0 | 0 | 0
