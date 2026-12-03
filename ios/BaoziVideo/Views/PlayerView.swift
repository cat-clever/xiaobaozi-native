import AVKit
import SwiftUI

struct PlayerView: View {
  let item: VodItem
  let initialEpisodeIndex: Int
  let onClose: () -> Void

  @State private var detail: VodDetail?
  @State private var currentVodId: String = ""
  @State private var episodeIndex: Int = 0
  @State private var lines: [PlayLine] = []
  @State private var selectedLine: PlayLine?
  @State private var qualities: [QualityOption] = []
  @State private var selectedQuality: Int?
  @State private var s2Candidates: [[String: Any]] = []
  @State private var s2SegmentIndex: Int = 0

  @State private var stream: ResolvedMediaStream?
  @State private var player = AVPlayer()
  @State private var nowPlaying = NowPlayingController()
  @State private var playGeneration: Int = 0
  @State private var loading = true
  @State private var error: String?
  @State private var showCastSheet = false
  @State private var showEpisodesSheet = false
  @State private var showSpeedSheet = false
  @State private var isFullscreen = false

  @State private var playbackSpeed: Float = 1.0
  @State private var synopsisExpanded = false
  @State private var episodesReversed = false
  @State private var episodesExpanded = false

  private let speeds: [Float] = [0.5, 0.75, 1.0, 1.25, 1.5, 2.0]
  private let collapsedEpisodeLimit = 12

  private var displayTitle: String {
    if let name = detail?.name, !name.isEmpty { return name }
    return item.title
  }

  private var currentEpisodeTitle: String {
    if let ep = detail?.episodes[safe: episodeIndex] {
      return ep.title
    }
    return "第\(episodeIndex + 1)集"
  }

  private var hasNextEpisode: Bool {
    guard let episodes = detail?.episodes else { return false }
    return episodeIndex + 1 < episodes.count
  }

  private var orderedEpisodes: [Episode] {
    guard let episodes = detail?.episodes else { return [] }
    return episodesReversed ? Array(episodes.reversed()) : episodes
  }

  private var validRating: String? {
    let trimmed = item.rating.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !trimmed.isEmpty, trimmed != "0", trimmed != "0.0", trimmed != "0分" else { return nil }
    return trimmed.hasSuffix("分") ? trimmed : "\(trimmed) 分"
  }

  private var metadataLine: String {
    var parts: [String] = []
    let year = (detail?.year.isEmpty == false ? detail?.year : item.year) ?? ""
    let area = (detail?.area.isEmpty == false ? detail?.area : item.area) ?? ""
    if !year.trimmingCharacters(in: .whitespaces).isEmpty { parts.append(year.trimmingCharacters(in: .whitespaces)) }
    if !area.trimmingCharacters(in: .whitespaces).isEmpty { parts.append(area.trimmingCharacters(in: .whitespaces)) }
    if !item.category.trimmingCharacters(in: .whitespaces).isEmpty {
      parts.append(item.category.trimmingCharacters(in: .whitespaces))
    }
    if !item.remarks.trimmingCharacters(in: .whitespaces).isEmpty {
      parts.append(item.remarks.trimmingCharacters(in: .whitespaces))
    }
    if validRating != nil {
      parts.append(item.sourceId.label)
    }
    return parts.joined(separator: " · ")
  }

  private var effectiveBlurb: String {
    if let b = detail?.blurb.trimmingCharacters(in: .whitespacesAndNewlines), !b.isEmpty { return b }
    let intro = item.intro.trimmingCharacters(in: .whitespacesAndNewlines)
    return intro
  }

  private var hasSynopsisOrCast: Bool {
    if !effectiveBlurb.isEmpty { return true }
    if let d = detail, (!d.director.isEmpty || !d.actor.isEmpty) { return true }
    return false
  }

  private func formatSpeed(_ sp: Float) -> String {
    if abs(sp - round(sp)) < 0.01 {
      return String(format: "%.1fx", sp)
    }
    return "\(sp)x"
  }

  var body: some View {
    VStack(spacing: 0) {
      // 顶部视频区（16:9 比例 / 全屏铺满）
      ZStack {
        Color.black
        NativeVideoPlayerView(player: player)
          .onDisappear {
            saveProgress()
          }
        if loading {
          ProgressView("正在解析播放地址…")
            .tint(.white)
            .foregroundColor(.white)
            .padding()
            .background(Color.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 12))
        }
      }
      .frame(maxWidth: .infinity, maxHeight: isFullscreen ? .infinity : nil)
      .aspectRatio(isFullscreen ? nil : 16 / 9, contentMode: .fit)
      .ignoresSafeArea(isFullscreen ? .all : [])
      .overlay(alignment: .top) {
        HStack(spacing: 8) {
          Button {
            if isFullscreen {
              toggleFullscreen()
            } else {
              cleanup()
              onClose()
            }
          } label: {
            Image(systemName: "chevron.left")
              .font(.system(size: 16, weight: .bold))
              .foregroundColor(.white)
              .frame(width: 34, height: 34)
          }

          VStack(alignment: .leading, spacing: 1) {
            Text(displayTitle)
              .font(.system(size: 15, weight: .bold))
              .foregroundColor(.white)
              .lineLimit(1)
            Text(stream?.lineName != nil ? "\(currentEpisodeTitle) · \(stream!.lineName)" : currentEpisodeTitle)
              .font(.system(size: 11))
              .foregroundColor(.white.opacity(0.8))
              .lineLimit(1)
          }

          Spacer(minLength: 4)

          HStack(spacing: 8) {
            AirPlayButtonView(tintColor: .white)
              .frame(width: 28, height: 28)
            Button {
              showCastSheet = true
            } label: {
              Image(systemName: "tv")
                .font(.system(size: 15, weight: .semibold))
                .foregroundColor(.white)
                .frame(width: 32, height: 32)
            }
            if let eps = detail?.episodes, !eps.isEmpty {
              Button {
                showEpisodesSheet = true
              } label: {
                Image(systemName: "list.bullet")
                  .font(.system(size: 15, weight: .semibold))
                  .foregroundColor(.white)
                  .frame(width: 32, height: 32)
              }
            }
            Button {
              toggleFullscreen()
            } label: {
              Image(systemName: isFullscreen ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")
                .font(.system(size: 14, weight: .semibold))
                .foregroundColor(.white)
                .frame(width: 32, height: 32)
            }
          }
        }
        .padding(.horizontal, 10)
        .padding(.top, 8)
        .padding(.bottom, 16)
        .background(
          LinearGradient(
            colors: [Color.black.opacity(0.75), Color.clear],
            startPoint: .top,
            endPoint: .bottom
          )
        )
      }

      if !isFullscreen {
        ScrollView {
          VStack(alignment: .leading, spacing: 14) {
            if let error {
              Text(error)
                .font(.caption)
                .foregroundColor(.red)
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.red.opacity(0.12), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }

            // 1. 标题 + 元信息 + 右侧评分/片源胶囊
            HStack(alignment: .center, spacing: 10) {
              VStack(alignment: .leading, spacing: 4) {
                Text(displayTitle)
                  .font(.system(size: 22, weight: .bold))
                  .foregroundColor(.primary)
                  .lineLimit(2)
                if !metadataLine.isEmpty {
                  Text(metadataLine)
                    .font(.system(size: 12.5))
                    .foregroundColor(.secondary)
                    .lineLimit(1)
                }
              }
              Spacer(minLength: 6)
              Text(validRating ?? item.sourceId.label)
                .font(.system(size: 13, weight: .bold))
                .foregroundColor(AppColors.accent)
                .padding(.horizontal, 11)
                .padding(.vertical, 5)
                .background(AppColors.accent.opacity(0.16), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(
                  RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .stroke(AppColors.accent.opacity(0.35), lineWidth: 0.8)
                )
            }

            // 2. 四格快捷操作栏
            HStack(spacing: 0) {
              quickActionButton(
                icon: "forward.end.fill",
                label: "下一集",
                active: false,
                enabled: hasNextEpisode
              ) {
                if let next = detail?.episodes[safe: episodeIndex + 1] {
                  Task { await playEpisode(next, quality: selectedQuality) }
                }
              }

              quickActionButton(
                icon: "speedometer",
                label: abs(playbackSpeed - 1.0) >= 0.01 ? "倍速 \(formatSpeed(playbackSpeed))" : "倍速",
                active: abs(playbackSpeed - 1.0) >= 0.01,
                enabled: true
              ) {
                showSpeedSheet = true
              }

              quickActionButton(
                icon: "tv",
                label: "投屏",
                active: false,
                enabled: true
              ) {
                showCastSheet = true
              }

              quickActionButton(
                icon: "arrow.up.left.and.arrow.down.right",
                label: "全屏",
                active: false,
                enabled: true
              ) {
                toggleFullscreen()
              }
            }
            .padding(.vertical, 2)

            // 3. 简介与演职表可折叠卡片
            if hasSynopsisOrCast {
              VStack(alignment: .leading, spacing: 8) {
                HStack {
                  Text("简介与演职表")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundColor(.primary)
                  Spacer()
                  Image(systemName: synopsisExpanded ? "chevron.up" : "chevron.down")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(.secondary)
                }

                if !effectiveBlurb.isEmpty {
                  Text(effectiveBlurb)
                    .font(.system(size: 13))
                    .foregroundColor(.secondary)
                    .lineSpacing(3)
                    .lineLimit(synopsisExpanded ? nil : 2)
                }

                if synopsisExpanded || effectiveBlurb.isEmpty {
                  if let director = detail?.director, !director.isEmpty {
                    Text("导演：\(director)")
                      .font(.system(size: 12.5))
                      .foregroundColor(.secondary)
                  }
                  if let actor = detail?.actor, !actor.isEmpty {
                    Text("主演：\(actor)")
                      .font(.system(size: 12.5))
                      .foregroundColor(.secondary)
                  }
                }
              }
              .padding(14)
              .frame(maxWidth: .infinity, alignment: .leading)
              .glassCard(cornerRadius: 14)
              .contentShape(Rectangle())
              .onTapGesture {
                withAnimation(.easeInOut(duration: 0.2)) {
                  synopsisExpanded.toggle()
                }
              }
            }

            // 4. 播放线路与选集卡片
            let hasSeasons = (detail?.seasons.count ?? 0) > 1
            let hasLines = !lines.isEmpty
            let hasQualities = !qualities.isEmpty
            let episodes = orderedEpisodes
            let hasEpisodes = !episodes.isEmpty

            if hasSeasons || hasLines || hasQualities || hasEpisodes {
              VStack(alignment: .leading, spacing: 12) {
                // 头部：竖条指示 + 标题 + 共N集徽章 + 正序/倒序
                HStack(spacing: 8) {
                  RoundedRectangle(cornerRadius: 2, style: .continuous)
                    .fill(AppColors.accent)
                    .frame(width: 3.5, height: 16)

                  Text("播放线路与选集")
                    .font(.system(size: 15.5, weight: .bold))
                    .foregroundColor(.primary)

                  if hasEpisodes {
                    Text("共 \(episodes.count) 集")
                      .font(.system(size: 11, weight: .bold))
                      .foregroundColor(AppColors.accent)
                      .padding(.horizontal, 8)
                      .padding(.vertical, 3)
                      .background(AppColors.accent.opacity(0.15), in: Capsule())
                  }

                  Spacer()

                  if episodes.count > 1 {
                    Button {
                      episodesReversed.toggle()
                    } label: {
                      HStack(spacing: 4) {
                        Image(systemName: "arrow.up.arrow.down")
                          .font(.system(size: 11, weight: .semibold))
                        Text(episodesReversed ? "倒序" : "正序")
                          .font(.system(size: 12, weight: .medium))
                      }
                      .foregroundColor(.primary)
                      .padding(.horizontal, 10)
                      .padding(.vertical, 5)
                      .background(Color.secondary.opacity(0.14), in: Capsule())
                      .overlay(Capsule().stroke(Color.primary.opacity(0.1), lineWidth: 0.8))
                    }
                  }
                }

                // 分季
                if let seasons = detail?.seasons, seasons.count > 1 {
                  ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                      ForEach(seasons) { s in
                        let active = s.sid == currentVodId
                        Button {
                          Task { await loadDetailAndPlay(vodId: s.sid, epIdx: 0) }
                        } label: {
                          outlinedChip(label: s.title, active: active, enabled: true)
                        }
                      }
                    }
                  }
                }

                // 线路 (源1)
                if hasLines {
                  ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                      ForEach(lines) { line in
                        let active = line.id == selectedLine?.id
                        let label = hasEpisodes ? "\(line.name) (\(episodes.count))" : line.name
                        Button {
                          if line.playable {
                            Task { await switchS1Line(line) }
                          }
                        } label: {
                          outlinedChip(label: label, active: active, enabled: line.playable)
                        }
                        .disabled(!line.playable)
                      }
                    }
                  }
                }

                // 清晰度 (源2)
                if hasQualities {
                  ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                      ForEach(qualities) { q in
                        let active = selectedQuality == q.value
                        Button {
                          selectedQuality = q.value
                          if let ep = detail?.episodes[safe: episodeIndex] {
                            Task { await playEpisode(ep, quality: q.value) }
                          }
                        } label: {
                          outlinedChip(label: q.label, active: active, enabled: true)
                        }
                      }
                    }
                  }
                }

                // 4列选集网格
                if hasEpisodes {
                  let visibleEpisodes = (!episodesExpanded && episodes.count > collapsedEpisodeLimit)
                    ? Array(episodes.prefix(collapsedEpisodeLimit))
                    : episodes
                  let cols = Array(repeating: GridItem(.flexible(), spacing: 8), count: 4)
                  LazyVGrid(columns: cols, spacing: 8) {
                    ForEach(visibleEpisodes) { ep in
                      let active = ep.episodeIndex == episodeIndex
                      Button {
                        Task { await playEpisode(ep, quality: selectedQuality) }
                      } label: {
                        HStack(spacing: 3) {
                          if active {
                            Image(systemName: "waveform")
                              .font(.system(size: 11, weight: .bold))
                          }
                          Text(ep.title)
                            .font(.system(size: 12.5, weight: active ? .bold : .regular))
                            .lineLimit(1)
                        }
                        .foregroundColor(active ? AppColors.badgeS2Text : .primary)
                        .frame(maxWidth: .infinity)
                        .frame(height: 38)
                        .padding(.horizontal, 4)
                        .background(
                          active ? AppColors.accent : Color.secondary.opacity(0.14),
                          in: RoundedRectangle(cornerRadius: 9, style: .continuous)
                        )
                        .overlay(
                          RoundedRectangle(cornerRadius: 9, style: .continuous)
                            .stroke(active ? Color.clear : Color.primary.opacity(0.08), lineWidth: 0.8)
                        )
                      }
                    }
                  }

                  // 展开全部 / 收起选集 胶囊按钮
                  if episodes.count > collapsedEpisodeLimit {
                    HStack {
                      Spacer()
                      Button {
                        withAnimation(.easeInOut(duration: 0.2)) {
                          episodesExpanded.toggle()
                        }
                      } label: {
                        HStack(spacing: 6) {
                          Image(systemName: episodesExpanded ? "chevron.up" : "chevron.down")
                            .font(.system(size: 12, weight: .bold))
                          Text(episodesExpanded ? "收起选集" : "展开全部 \(episodes.count) 集")
                            .font(.system(size: 13, weight: .semibold))
                        }
                        .foregroundColor(AppColors.accent)
                        .padding(.horizontal, 22)
                        .padding(.vertical, 9)
                        .background(AppColors.accent.opacity(0.14), in: Capsule())
                        .overlay(Capsule().stroke(AppColors.accent.opacity(0.55), lineWidth: 1))
                      }
                      Spacer()
                    }
                    .padding(.top, 4)
                  }
                }
              }
              .padding(14)
              .glassCard(cornerRadius: 14)
            }
          }
          .padding(14)
        }
      }
    }
    .sheet(isPresented: $showCastSheet) {
      CastSheetView(
        title: "\(displayTitle) - \(currentEpisodeTitle)",
        prepareCastSource: {
          if item.sourceId == .s1 {
            return try await StreamResolver.castSourceForSource1(lines: lines, preferred: selectedLine)
          } else {
            guard let cand = s2Candidates[safe: s2SegmentIndex] else {
              throw AppApiError.api("当前没有可投屏的播放地址")
            }
            return try StreamResolver.castSourceForSource2Candidate(cand)
          }
        }
      )
    }
    .sheet(isPresented: $showEpisodesSheet) {
      NavigationView {
        ScrollView {
          let cols = Array(repeating: GridItem(.flexible(), spacing: 8), count: 4)
          LazyVGrid(columns: cols, spacing: 8) {
            ForEach(orderedEpisodes) { ep in
              let active = ep.episodeIndex == episodeIndex
              Button {
                showEpisodesSheet = false
                Task { await playEpisode(ep, quality: selectedQuality) }
              } label: {
                HStack(spacing: 3) {
                  if active {
                    Image(systemName: "waveform")
                      .font(.system(size: 11, weight: .bold))
                  }
                  Text(ep.title)
                    .font(.system(size: 12.5, weight: active ? .bold : .regular))
                    .lineLimit(1)
                }
                .foregroundColor(active ? AppColors.badgeS2Text : .primary)
                .frame(maxWidth: .infinity)
                .frame(height: 38)
                .background(
                  active ? AppColors.accent : Color.secondary.opacity(0.14),
                  in: RoundedRectangle(cornerRadius: 9, style: .continuous)
                )
              }
            }
          }
          .padding(16)
        }
        .navigationTitle("选集（共 \(orderedEpisodes.count) 集）")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
          ToolbarItem(placement: .navigationBarTrailing) {
            Button("关闭") { showEpisodesSheet = false }
          }
        }
      }
    }
    .confirmationDialog("播放倍速", isPresented: $showSpeedSheet, titleVisibility: .visible) {
      ForEach(speeds, id: \.self) { sp in
        Button(abs(playbackSpeed - sp) < 0.01 ? "✓ \(formatSpeed(sp))" : formatSpeed(sp)) {
          applyPlaybackSpeed(sp)
        }
      }
      Button("取消", role: .cancel) {}
    }
    .task {
      episodeIndex = initialEpisodeIndex
      currentVodId = item.id
      await loadDetailAndPlay(vodId: item.id, epIdx: initialEpisodeIndex)
    }
    .onDisappear {
      cleanup()
    }
  }

  private func quickActionButton(
    icon: String,
    label: String,
    active: Bool,
    enabled: Bool,
    action: @escaping () -> Void
  ) -> some View {
    Button(action: action) {
      VStack(spacing: 5) {
        Image(systemName: icon)
          .font(.system(size: 19, weight: .medium))
          .foregroundColor(active ? AppColors.accent : .primary)
        Text(label)
          .font(.system(size: 12, weight: active ? .semibold : .regular))
          .foregroundColor(active ? AppColors.accent : .secondary)
          .lineLimit(1)
      }
      .frame(maxWidth: .infinity)
      .padding(.vertical, 6)
      .opacity(enabled ? 1.0 : 0.38)
    }
    .disabled(!enabled)
  }

  private func outlinedChip(label: String, active: Bool, enabled: Bool) -> some View {
    Text(label)
      .font(.system(size: 13, weight: active ? .bold : .regular))
      .foregroundColor(active ? AppColors.accent : (enabled ? .primary : .secondary))
      .padding(.horizontal, 14)
      .padding(.vertical, 7)
      .background(
        active ? AppColors.accent.opacity(0.15) : Color.secondary.opacity(0.14),
        in: Capsule()
      )
      .overlay(
        Capsule().stroke(active ? AppColors.accent : Color.primary.opacity(0.1), lineWidth: active ? 1.2 : 0.8)
      )
      .opacity(enabled ? 1.0 : 0.45)
  }

  private func applyPlaybackSpeed(_ sp: Float) {
    playbackSpeed = sp
    if #available(iOS 16.0, *) {
      player.defaultRate = sp
    }
    if player.rate > 0 {
      player.rate = sp
    }
  }

  private func loadDetailAndPlay(vodId: String, epIdx: Int) async {
    loading = true
    error = nil
    currentVodId = vodId
    do {
      let d = try await Aggregator.shared.detail(sourceId: item.sourceId, id: vodId)
      detail = d
      qualities = d.qualities
      if selectedQuality == nil, !d.qualities.isEmpty {
        if let q720 = d.qualities.first(where: { $0.label.lowercased().contains("720") || $0.value == 2 }) {
          selectedQuality = q720.value
        } else {
          selectedQuality = d.qualities.first?.value
        }
      }
      let targetIdx = min(epIdx, max(0, d.episodes.count - 1))
      if let ep = d.episodes[safe: targetIdx] {
        await playEpisode(ep, quality: selectedQuality)
      } else {
        error = "没有可播放的分集"
        loading = false
      }
    } catch {
      self.error = error.localizedDescription
      loading = false
    }
  }

  private func playEpisode(_ ep: Episode, quality: Int?) async {
    playGeneration += 1
    let gen = playGeneration
    loading = true
    error = nil
    episodeIndex = ep.episodeIndex
    player.pause()
    player.replaceCurrentItem(with: nil)
    stream?.dispose()
    stream = nil

    do {
      if item.sourceId == .s1 {
        let fetchedLines = try await Source1Service.shared.playLinesFor(vodId: currentVodId, episode: ep)
        if gen != playGeneration { return }
        lines = fetchedLines
        let picked = StreamResolver.pickPlayableLine(fetchedLines)
        selectedLine = picked
        let resolved = try await StreamResolver.resolveSource1(lines: fetchedLines, preferred: picked)
        if gen != playGeneration {
          resolved.dispose()
          return
        }
        startPlayback(resolved)
      } else {
        let cands = try await Source2Service.shared.playFor(sid: currentVodId, episode: ep, quality: quality)
        if gen != playGeneration { return }
        s2Candidates = cands
        s2SegmentIndex = 0
        guard let first = cands.first else {
          throw AppApiError.api("没有拿到播放地址（该集可能受限或上游抖动）")
        }
        let resolved = try await StreamResolver.resolveSource2Candidate(first)
        if gen != playGeneration {
          resolved.dispose()
          return
        }
        startPlayback(resolved)
      }
    } catch {
      if gen == playGeneration {
        self.error = error.localizedDescription
      }
    }
    if gen == playGeneration {
      loading = false
    }
  }

  private func switchS1Line(_ line: PlayLine) async {
    playGeneration += 1
    let gen = playGeneration
    loading = true
    error = nil
    selectedLine = line
    player.pause()
    player.replaceCurrentItem(with: nil)
    stream?.dispose()
    stream = nil
    do {
      let resolved = try await StreamResolver.resolveSource1(lines: lines, preferred: line)
      if gen != playGeneration {
        resolved.dispose()
        return
      }
      startPlayback(resolved)
    } catch {
      if gen == playGeneration {
        self.error = error.localizedDescription
      }
    }
    if gen == playGeneration {
      loading = false
    }
  }

  private func startPlayback(_ resolved: ResolvedMediaStream) {
    stream = resolved
    guard let url = URL(string: resolved.streamUrl) else {
      error = "播放地址无效"
      return
    }
    try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
    try? AVAudioSession.sharedInstance().setActive(true)
    let asset = AVURLAsset(url: url)
    let playerItem = AVPlayerItem(asset: asset)
    player.allowsExternalPlayback = true
    player.audiovisualBackgroundPlaybackPolicy = .continuesIfPossible
    player.preventsDisplaySleepDuringVideoPlayback = true
    UIApplication.shared.isIdleTimerDisabled = true
    player.replaceCurrentItem(with: playerItem)
    if #available(iOS 16.0, *) {
      player.defaultRate = playbackSpeed
    }
    player.play()
    if abs(playbackSpeed - 1.0) >= 0.01 {
      player.rate = playbackSpeed
    }
    nowPlaying.attach(
      player: player,
      title: displayTitle,
      episodeTitle: currentEpisodeTitle,
      artworkUrl: detail?.pic ?? item.coverUrl
    )
  }

  private func saveProgress() {
    let sec = CMTimeGetSeconds(player.currentTime())
    if sec.isFinite && sec > 0 {
      StorageManager.shared.saveWatchRecord(WatchRecord(
        id: item.id,
        sourceId: item.sourceId,
        title: displayTitle,
        cover: detail?.pic ?? item.coverUrl,
        episodeIndex: episodeIndex,
        positionSec: sec,
        updatedAt: Date().timeIntervalSince1970
      ))
    }
  }

  private func toggleFullscreen() {
    isFullscreen.toggle()
    applyOrientation(landscape: isFullscreen)
  }

  private func applyOrientation(landscape: Bool) {
    let mask: UIInterfaceOrientationMask = landscape ? .landscapeRight : .portrait
    for scene in UIApplication.shared.connectedScenes {
      guard let windowScene = scene as? UIWindowScene else { continue }
      windowScene.keyWindow?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
      windowScene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in }
    }
  }

  private func cleanup() {
    UIApplication.shared.isIdleTimerDisabled = false
    playGeneration += 1
    if isFullscreen {
      isFullscreen = false
      applyOrientation(landscape: false)
    }
    saveProgress()
    nowPlaying.clear()
    player.pause()
    player.replaceCurrentItem(with: nil)
    stream?.dispose()
    stream = nil
  }
}

private extension Array {
  subscript(safe index: Int) -> Element? {
    indices.contains(index) ? self[index] : nil
  }
}

private struct NativeVideoPlayerView: UIViewControllerRepresentable {
  let player: AVPlayer

  func makeUIViewController(context: Context) -> AVPlayerViewController {
    let vc = AVPlayerViewController()
    vc.player = player
    vc.allowsPictureInPicturePlayback = true
    if #available(iOS 14.2, *) {
      vc.canStartPictureInPictureAutomaticallyFromInline = true
    }
    vc.entersFullScreenWhenPlaybackBegins = false
    vc.exitsFullScreenWhenPlaybackEnds = false
    return vc
  }

  func updateUIViewController(_ uiViewController: AVPlayerViewController, context: Context) {
    if uiViewController.player !== player {
      uiViewController.player = player
    }
  }
}
