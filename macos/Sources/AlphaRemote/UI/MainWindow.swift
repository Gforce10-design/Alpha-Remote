import AppKit

// MARK: - HubViewController

@MainActor
final class HubViewController: NSViewController {
    let model: HubViewModel
    private let onDesiredHeight: ((CGFloat) -> Void)?

    let rootView = ThemedView(
        frame: NSRect(x: 0, y: 0, width: HubTheme.windowWidth, height: HubTheme.initialHeight),
        translatesMask: true,
        style: .windowBackground
    )

    // Titlebar controls
    let titlebarTabsContainer = ThemedView(style: .fill(.labelColor, alpha: 0.06))
    var tailscaleTabBtn: ShareTabButton!
    var directTabBtn: ShareTabButton!
    let statusPill = ThemedView(pill: true)
    private let statusDot = HubTheme.makeDot(size: 7, color: .systemGreen)
    let statusLabel = HubTheme.makeLabel("", size: 12, weight: .semibold)

    // Scroll & body
    private let scrollView = NSScrollView()
    private let documentView = ThemedView(flipped: true)
    private let bodyStack = HubTheme.makeStack(orientation: .vertical, alignment: .width, spacing: 18)

    // Share section
    private let shareTitleLabel = HubTheme.makeLabel("", size: 12, weight: .semibold, color: .secondaryLabelColor)
    var permissionsBanner: PermissionsBanner!
    let shareCard = HubTheme.makeCard(cornerRadius: 14, hasShadow: true)
    let tailscaleCard = TailscaleShareCard()
    let directCard = DirectShareCard()

    // Devices section
    private let devicesTitleLabel = HubTheme.makeLabel("", size: 12, weight: .semibold, color: .secondaryLabelColor)
    private let devicesSpinner = NSProgressIndicator()
    let emptyCard = HubTheme.makeCard(cornerRadius: 14, hasShadow: false)
    private let emptyIconView = NSImageView()
    private let emptyTitleLabel = HubTheme.makeLabel("", size: 14, weight: .semibold, singleLine: true)
    private let emptySubtitleLabel = HubTheme.makeLabel("", size: 12.5, color: .secondaryLabelColor, singleLine: false)
    private let emptyAICopyButton = ModernButton(variant: .secondary, compact: true, title: AppLanguage.shared.t("ai.copy"))
    let peersCard = HubTheme.makeCard(cornerRadius: 14, hasShadow: true)
    private let peersStack = HubTheme.makeStack(orientation: .vertical, alignment: .width, spacing: 0)

    // Footer
    private let footerBar = ThemedView(style: .footerBar)
    private let footerUpdateBox = NSView()
    private(set) var currentFooterUpdateView: NSView?
    private var lastFooterUpdaterState: AppUpdater.State?
    private var lastFooterLanguageCode: String?
    private var lastFooterAppVersion: String?
    private let displayErrorLabel = HubTheme.makeLabel("", size: 12, color: .systemRed)
    let launchAtLoginCheckbox = NSButton(checkboxWithTitle: "", target: nil, action: nil)
    let passwordButton = NSButton(title: "", target: nil, action: nil)

    private var observers: [NSObjectProtocol] = []
    private var peerRowsByID: [String: PeerRow] = [:]
    private var renderedPeerIDs: [String] = []
    private var expandedSections=Set<DevicePlace>()
    private var renderedState: HubState?

    init(model: HubViewModel, onDesiredHeight: ((CGFloat) -> Void)? = nil) {
        self.model = model
        self.onDesiredHeight = onDesiredHeight
        super.init(nibName: nil, bundle: nil)
    }

    required convenience init?(coder: NSCoder) { fatalError() }

    deinit {
        for observer in observers {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    override func loadView() {
        self.view = rootView
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        buildHierarchy()
        bindCallbacks()
        render(model.makeState(), force: true)
    }

    private func buildHierarchy() {
        rootView.onRefreshShortcut = { [weak self] in
            guard let self else { return }
            self.model.refreshPeers()
        }

        // 1. Titlebar (44 pt total: 8 pt top padding + 36 pt bar)
        let titlebarContainer = NSView()
        titlebarContainer.translatesAutoresizingMaskIntoConstraints = false
        let titlebarBar = NSView()
        titlebarBar.translatesAutoresizingMaskIntoConstraints = false
        titlebarContainer.addSubview(titlebarBar)
        rootView.addSubview(titlebarContainer)

        tailscaleTabBtn = ShareTabButton(title: "Tailscale") { [weak self] in self?.model.shareTab = .tailscale }
        directTabBtn = ShareTabButton(title: "LAN / VPN") { [weak self] in self?.model.shareTab = .direct }
        titlebarTabsContainer.layer?.cornerRadius = 8
        titlebarTabsContainer.layer?.cornerCurve = .continuous
        let tabsStack = HubTheme.makeStack([tailscaleTabBtn.control, directTabBtn.control], orientation: .horizontal, alignment: .centerY, spacing: 2)
        titlebarTabsContainer.addSubview(tabsStack)
        tabsStack.pinEdges(to: titlebarTabsContainer, inset: 2)

        // Status pill
        let statusStack = HubTheme.makeStack([statusDot, statusLabel], orientation: .horizontal, alignment: .centerY, spacing: 6)
        statusPill.addSubview(statusStack)
        statusStack.pinEdges(to: statusPill, horizontal: 10, vertical: 5)

        titlebarBar.addSubview(titlebarTabsContainer)
        titlebarBar.addSubview(statusPill)
        let brand = HubTheme.makeLabel("Alpha Remote", size: 14, weight: .semibold, color: .labelColor)
        brand.translatesAutoresizingMaskIntoConstraints = false
        titlebarBar.addSubview(brand)
        brand.centerXAnchor.constraint(equalTo: titlebarBar.centerXAnchor).isActive = true
        brand.centerYAnchor.constraint(equalTo: titlebarBar.centerYAnchor).isActive = true

        NSLayoutConstraint.activate([
            titlebarContainer.topAnchor.constraint(equalTo: rootView.topAnchor),
            titlebarContainer.leadingAnchor.constraint(equalTo: rootView.leadingAnchor),
            titlebarContainer.trailingAnchor.constraint(equalTo: rootView.trailingAnchor),
            titlebarContainer.heightAnchor.constraint(equalToConstant: HubTheme.titlebarHeight),

            titlebarBar.topAnchor.constraint(equalTo: titlebarContainer.topAnchor, constant: 6),
            titlebarBar.leadingAnchor.constraint(equalTo: titlebarContainer.leadingAnchor),
            titlebarBar.trailingAnchor.constraint(equalTo: titlebarContainer.trailingAnchor),
            titlebarBar.heightAnchor.constraint(equalToConstant: 36),

            titlebarTabsContainer.centerXAnchor.constraint(equalTo: titlebarBar.centerXAnchor),
            titlebarTabsContainer.centerYAnchor.constraint(equalTo: titlebarBar.centerYAnchor),

            statusPill.leadingAnchor.constraint(greaterThanOrEqualTo: titlebarTabsContainer.trailingAnchor, constant: 8),
            statusPill.trailingAnchor.constraint(equalTo: titlebarBar.trailingAnchor, constant: -13),
            statusPill.centerYAnchor.constraint(equalTo: titlebarBar.centerYAnchor)
        ])

        // 2. ScrollView & Body
        scrollView.translatesAutoresizingMaskIntoConstraints = false
        scrollView.drawsBackground = false
        scrollView.hasVerticalScroller = true
        scrollView.hasHorizontalScroller = false
        scrollView.autohidesScrollers = true
        scrollView.borderType = .noBorder
        scrollView.scrollerStyle = .overlay
        rootView.addSubview(scrollView)

        scrollView.documentView = documentView
        documentView.addSubview(bodyStack)
        documentView.widthAnchor.constraint(equalTo: scrollView.contentView.widthAnchor).isActive = true
        bodyStack.pinEdges(to: documentView, top: 10, leading: 18, bottom: 18, trailing: 18)

        // Share section
        permissionsBanner = PermissionsBanner { [weak self] kind in self?.model.requestPermission(kind) }
        let shareCardContent = HubTheme.makeStack([tailscaleCard.view, directCard.view], orientation: .vertical, alignment: .width, spacing: 0)
        shareCard.addSubview(shareCardContent)
        shareCardContent.pinEdges(to: shareCard, inset: 16)

        let shareSection = HubTheme.makeStack([shareTitleLabel, permissionsBanner.view, shareCard], orientation: .vertical, alignment: .width, spacing: 9)
        bodyStack.addArrangedSubview(shareSection)

        // Devices section
        devicesSpinner.style = .spinning
        devicesSpinner.controlSize = .mini
        devicesSpinner.translatesAutoresizingMaskIntoConstraints = false
        devicesSpinner.isHidden = true
        devicesTitleLabel.setContentHuggingPriority(.required, for: .horizontal)

        let connect = ModernButton(variant: .secondary, compact: true, title: AppLanguage.t("menu.viewer"))
        connect.onClick = { [weak self] in self?.model.onOpenViewer?() }
        connect.setAccessibilityIdentifier("alpha-connect")
        let devicesHeader = HubTheme.makeStack([devicesTitleLabel, devicesSpinner, HubTheme.makeSpacer(priority: .init(1)), connect], orientation: .horizontal, alignment: .centerY, spacing: 6)

        emptyIconView.translatesAutoresizingMaskIntoConstraints = false
        emptyIconView.contentTintColor = .secondaryLabelColor
        emptyIconView.setContentHuggingPriority(.required, for: .horizontal)
        emptyIconView.setContentCompressionResistancePriority(.required, for: .horizontal)
        emptySubtitleLabel.preferredMaxLayoutWidth = 380
        emptyAICopyButton.isHidden = true
        emptyAICopyButton.onClick = { [weak self] in self?.model.copyTroubleshootingForAI(.discovery) }
        let emptyTextStack = HubTheme.makeStack([emptyTitleLabel, emptySubtitleLabel, emptyAICopyButton], orientation: .vertical, alignment: .leading, spacing: 6)
        let emptyRow = HubTheme.makeStack([emptyIconView, emptyTextStack], orientation: .horizontal, alignment: .centerY, spacing: 14)
        emptyCard.addSubview(emptyRow)
        emptyRow.pinEdges(to: emptyCard, inset: 16)

        peersCard.addSubview(peersStack)
        peersStack.pinEdges(to: peersCard)

        let devicesSection = HubTheme.makeStack([devicesHeader, emptyCard, peersCard], orientation: .vertical, alignment: .width, spacing: 9)
        bodyStack.addArrangedSubview(devicesSection)

        // 3. Footer Divider & Footer Bar
        let footerDivider = HubTheme.makeDivider(alpha: 0.5)
        rootView.addSubview(footerDivider)
        rootView.addSubview(footerBar)

        footerUpdateBox.translatesAutoresizingMaskIntoConstraints = false
        footerUpdateBox.setContentHuggingPriority(.required, for: .horizontal)
        footerUpdateBox.setContentCompressionResistancePriority(.required, for: .horizontal)
        footerUpdateBox.pinSize(height: 24)

        displayErrorLabel.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)

        launchAtLoginCheckbox.target = self
        launchAtLoginCheckbox.action = #selector(toggleLaunchAtLogin(_:))
        launchAtLoginCheckbox.translatesAutoresizingMaskIntoConstraints = false
        launchAtLoginCheckbox.setContentHuggingPriority(.required, for: .horizontal)

        passwordButton.target = self
        passwordButton.action = #selector(setRemotePassword(_:))
        passwordButton.bezelStyle = .inline
        passwordButton.controlSize = .small
        passwordButton.translatesAutoresizingMaskIntoConstraints = false
        passwordButton.setContentHuggingPriority(.required, for: .horizontal)
        passwordButton.setAccessibilityIdentifier("remote-password")

        let footerStack = HubTheme.makeStack([
            footerUpdateBox,
            displayErrorLabel,
            HubTheme.makeSpacer(),
            passwordButton,
            launchAtLoginCheckbox
        ], orientation: .horizontal, alignment: .centerY, spacing: 12)
        footerBar.addSubview(footerStack)
        footerStack.pinEdges(to: footerBar, horizontal: 18, vertical: 12)

        NSLayoutConstraint.activate([
            scrollView.topAnchor.constraint(equalTo: titlebarContainer.bottomAnchor),
            scrollView.leadingAnchor.constraint(equalTo: rootView.leadingAnchor),
            scrollView.trailingAnchor.constraint(equalTo: rootView.trailingAnchor),
            scrollView.bottomAnchor.constraint(equalTo: footerDivider.topAnchor),

            footerDivider.leadingAnchor.constraint(equalTo: rootView.leadingAnchor),
            footerDivider.trailingAnchor.constraint(equalTo: rootView.trailingAnchor),
            footerDivider.bottomAnchor.constraint(equalTo: footerBar.topAnchor),

            footerBar.leadingAnchor.constraint(equalTo: rootView.leadingAnchor),
            footerBar.trailingAnchor.constraint(equalTo: rootView.trailingAnchor),
            footerBar.bottomAnchor.constraint(equalTo: rootView.bottomAnchor)
        ])
    }

    /// Orange until a password exists: remote access is refused without one.
    private func updatePasswordButton() {
        let isSet = model.passwordSet
        passwordButton.attributedTitle = NSAttributedString(
            string: AppLanguage.t(isSet ? "hub.password" : "hub.passwordUnset"),
            attributes: [
                .font: NSFont.systemFont(ofSize: 11.5, weight: isSet ? .regular : .semibold),
                .foregroundColor: isSet ? NSColor.secondaryLabelColor : NSColor.systemOrange
            ])
        passwordButton.toolTip = AppLanguage.t("hub.passwordHelp")
    }

    @objc private func setRemotePassword(_ sender: NSButton) {
        model.onSetPassword?()
    }

    private func bindCallbacks() {
        model.onPasswordSetChange = { [weak self] in self?.updatePasswordButton() }
        tailscaleCard.onCopyLink = { [weak self] in self?.model.copyURL() }
        tailscaleCard.onCopyErrorForAI = { [weak self] in self?.model.copyTroubleshootingForAI(.tailscale) }

        directCard.onToggleEnabled = { [weak self] in self?.model.setDirectEnabled($0) }
        directCard.onSelectAddress = { [weak self] in self?.model.selectedDirectAddress = $0 }
        directCard.onCopyLink = { [weak self] in self?.model.copyDirectURL() }
        directCard.onRotateToken = { [weak self] in self?.model.rotateDirectToken() }
        directCard.onCopyErrorForAI = { [weak self] in self?.model.copyTroubleshootingForAI(.direct) }
        directCard.onSetPort = { [weak self] port, done in
            guard let self else { done(nil); return }
            self.model.setDirectPort(port, completion: done)
        }

        model.onChange = { [weak self] state in self?.render(state) }

        let langObs = NotificationCenter.default.addObserver(forName: AppLanguage.didChangeNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self else { return }
                self.render(self.model.makeState())
            }
        }
        let updObs = NotificationCenter.default.addObserver(forName: AppUpdater.didChangeNotification, object: model.updater, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self else { return }
                self.render(self.model.makeState())
            }
        }
        observers = [langObs, updObs]
    }

    func render(_ state: HubState, force: Bool = false) {
        guard force || state != renderedState else { return }
        renderedState = state

        let lang = AppLanguage.shared
        let permissionsReady = state.screenRecording && state.accessibility

        // Titlebar tabs & right controls
        let tsActive = state.remoteURL != nil && state.networkError == nil
        let dnActive = state.directEnabled && state.directError == nil
        tailscaleTabBtn.update(selected: state.shareTab == .tailscale, active: tsActive)
        directTabBtn.update(selected: state.shareTab == .direct, active: dnActive)
        // Direct Network (LAN / VPN) is disabled in this fork, so the one remaining tab is not shown.
        titlebarTabsContainer.isHidden = true

        let online = tsActive || dnActive
        let ready = online && permissionsReady
        statusLabel.stringValue = !online
            ? lang.t("status.offline")
            : (!permissionsReady
                ? lang.t("status.setupNeeded")
                : (state.connections > 0
                    ? lang.t("status.connected", ["count": "\(state.connections)"])
                    : lang.t("status.ready")))
        let statusColor: NSColor = ready ? .systemGreen : .systemOrange
        statusLabel.textColor = ready ? .labelColor : .systemOrange
        statusDot.style = .fill(statusColor)
        statusPill.style = .fill(statusColor, alpha: 0.11)

        // Share section
        shareTitleLabel.stringValue = lang.t("share.title")
        permissionsBanner.view.isHidden = permissionsReady
        shareCard.isHidden = !permissionsReady
        if !permissionsReady {
            directCard.closePortPopover()
            permissionsBanner.update(state: state, lang: lang)
        } else {
            let showTailscale = state.shareTab == .tailscale
            tailscaleCard.view.isHidden = !showTailscale
            directCard.view.isHidden = showTailscale
            if showTailscale {
                directCard.closePortPopover()
                tailscaleCard.update(state: state, lang: lang)
            } else {
                directCard.update(state: state, lang: lang)
            }
        }

        // Devices section
        let devices=state.peers.filter{(state.sections[$0.id] ?? .main) == .main}
        let controlCount = devices.filter { $0.available && !$0.viewOnly }.count
        let viewCount = devices.filter { $0.available && $0.viewOnly }.count
        let checking = devices.filter { $0.issue == .checking }.count
        let blocked = devices.count - controlCount - viewCount - checking
        devicesTitleLabel.stringValue = lang.resolvedCode == "ko"
            ? "내 기기 \(devices.count)대 · 제어 \(controlCount) · 보기 \(viewCount) · 불가 \(blocked)"
            : "My devices \(devices.count) · Control \(controlCount) · View \(viewCount) · Unavailable \(blocked)"
        if checking>0 { devicesTitleLabel.stringValue += lang.resolvedCode == "ko" ? " · 확인 중 \(checking)" : " · Checking \(checking)" }
        let showSpinner = state.discovering && state.peers.isEmpty
        devicesSpinner.isHidden = !showSpinner
        if showSpinner { devicesSpinner.startAnimation(nil) } else { devicesSpinner.stopAnimation(nil) }

        if let error = state.discoveryError, state.peers.isEmpty {
            emptyCard.isHidden = false
            peersCard.isHidden = true
            clearPeerRowsIfNeeded()
            let showAI = !AITroubleshoot.isSimpleTailscalePrerequisite(error)
            let tunRequired = error == TSAccess.AccessError.tunRequired.errorDescription
            emptyIconView.image = HubTheme.symbolImage("wifi.exclamationmark", size: 22, weight: .regular)
            emptyTitleLabel.stringValue = lang.t("devices.errorTitle")
            emptySubtitleLabel.stringValue = tunRequired
                ? lang.t("tailscale.tunRequired")
                : (showAI ? lang.t("ai.tailscaleFailed") : error)
            emptyAICopyButton.isHidden = !showAI
            if showAI {
                configureAICopyButton(emptyAICopyButton, copied: state.aiCopiedTarget == .discovery, lang: lang)
            }
        } else if state.peers.isEmpty {
            emptyCard.isHidden = false
            peersCard.isHidden = true
            clearPeerRowsIfNeeded()
            emptyIconView.image = HubTheme.symbolImage("laptopcomputer.and.iphone", size: 22, weight: .regular)
            emptyTitleLabel.stringValue = state.discovering ? lang.t("devices.looking") : lang.t("devices.emptyTitle")
            emptySubtitleLabel.stringValue = state.discovering ? lang.t("devices.emptySub") :
                lang.resolvedCode == "ko" ? "현재 Tailscale 계정에서 확인된 다른 기기가 없습니다." : "No other devices found for this Tailscale account."
            emptyAICopyButton.isHidden = true
        } else {
            emptyCard.isHidden = true
            peersCard.isHidden = false
            syncPeerRows(state: state, lang: lang)
        }

        // Footer
        updateFooterUpdaterControl(state: state, lang: lang)
        displayErrorLabel.stringValue = state.displayError ?? ""
        displayErrorLabel.isHidden = (state.displayError == nil)

        let checkboxAttrs: [NSAttributedString.Key: Any] = [
            .font: NSFont.systemFont(ofSize: 12.5),
            .foregroundColor: NSColor.secondaryLabelColor
        ]
        launchAtLoginCheckbox.attributedTitle = NSAttributedString(string: lang.t("footer.launchAtLogin"), attributes: checkboxAttrs)
        launchAtLoginCheckbox.state = state.launchAtLogin ? .on : .off
        updatePasswordButton()

        notifyDesiredHeight()
    }

    private func makeFooterHoverControl(hoverTint: NSColor, hoverAlpha: CGFloat) -> HubActionControl {
        let btn = HubActionControl()
        btn.wantsLayer = true
        btn.translatesAutoresizingMaskIntoConstraints = false
        btn.tracksHover = true
        btn.focusRingCornerRadius = 6
        btn.layer?.cornerRadius = 6
        btn.layer?.cornerCurve = .continuous
        btn.hoverFill = (hoverTint, 0, hoverAlpha)
        return btn
    }

    private func makeFooterIconButton(symbol: String, size: CGFloat, tint: NSColor, tooltip: String, a11y: String, onClick: @escaping () -> Void) -> NSView {
        let btn = makeFooterHoverControl(hoverTint: tint, hoverAlpha: 0.12)
        let icon = HubTheme.makeSymbolView(symbol, size: size, weight: .semibold, tint: tint)
        btn.addSubview(icon)
        btn.pinSize(width: 24, height: 22)
        icon.pinCenter(in: btn)
        btn.toolTip = tooltip
        btn.customAccessibilityLabel = a11y
        btn.onClick = onClick
        return btn
    }

    private func makeFooterSpinnerBox(tooltip: String) -> NSView {
        let box = NSView()
        box.translatesAutoresizingMaskIntoConstraints = false
        let sp = NSProgressIndicator()
        sp.style = .spinning
        sp.controlSize = .small
        sp.translatesAutoresizingMaskIntoConstraints = false
        sp.startAnimation(nil)
        box.addSubview(sp)
        box.toolTip = tooltip
        box.pinSize(width: 22, height: 22)
        sp.pinCenter(in: box)
        return box
    }

    private func updateFooterUpdaterControl(state: HubState, lang: AppLanguage) {
        if lastFooterUpdaterState == state.updaterState,
           lastFooterLanguageCode == state.languageCode,
           lastFooterAppVersion == state.appVersion,
           currentFooterUpdateView != nil {
            return
        }

        if case .downloading(let version, let progress) = state.updaterState,
           case .downloading = lastFooterUpdaterState,
           let ring = currentFooterUpdateView as? CustomDrawView {
            ring.content = .progressRing(progress)
            ring.toolTip = lang.t("update.downloading", ["version": version, "pct": "\(Int(progress * 100))"])
            lastFooterUpdaterState = state.updaterState
            lastFooterLanguageCode = state.languageCode
            lastFooterAppVersion = state.appVersion
            return
        }

        currentFooterUpdateView?.removeFromSuperview()
        let next: NSView

        let updater = model.updater
        switch state.updaterState {
        case .available(let release):
            let text = lang.t("menu.updateAvailable", ["version": release.version])
            next = makeFooterIconButton(symbol: "arrow.up.circle.fill", size: 16, tint: .controlAccentColor, tooltip: text, a11y: text) {
                updater.presentAvailableUpdate(release)
            }
        case .downloading(let version, let progress):
            let ring = CustomDrawView(width: 23, height: 15, content: .progressRing(progress))
            ring.toolTip = lang.t("update.downloading", ["version": version, "pct": "\(Int(progress * 100))"])
            next = ring
        case .verifying:
            next = makeFooterSpinnerBox(tooltip: lang.t("update.verifying"))
        case .installing:
            next = makeFooterSpinnerBox(tooltip: lang.t("update.installing"))
        case .error(let message):
            let a11y = message.isEmpty ? lang.t("menu.checkUpdates") : message
            next = makeFooterIconButton(symbol: "exclamationmark.circle.fill", size: 15, tint: .systemOrange, tooltip: message, a11y: a11y) {
                updater.retryInstall()
            }
        case .idle, .checking:
            let btn = makeFooterHoverControl(hoverTint: .labelColor, hoverAlpha: 0.06)
            let versionLabel = HubTheme.makeLabel("v\(state.appVersion)", size: 12, weight: .medium, monospaced: true, color: .secondaryLabelColor)
            versionLabel.setContentCompressionResistancePriority(.required, for: .horizontal)
            let stack = HubTheme.makeStack([versionLabel], orientation: .horizontal, alignment: .centerY, spacing: 5)
            if case .checking = state.updaterState {
                let sp = NSProgressIndicator()
                sp.style = .spinning
                sp.controlSize = .mini
                sp.startAnimation(nil)
                stack.addArrangedSubview(sp)
            }
            btn.addSubview(stack)
            stack.pinEdges(to: btn, horizontal: 6, vertical: 2)
            btn.hoverLabel = versionLabel
            btn.toolTip = lang.t("menu.checkUpdates")
            btn.customAccessibilityLabel = "v\(state.appVersion), \(lang.t("menu.checkUpdates"))"
            btn.onClick = { updater.checkForUpdates(manual: true) }
            next = btn
        }

        footerUpdateBox.addSubview(next)
        NSLayoutConstraint.activate([
            next.leadingAnchor.constraint(equalTo: footerUpdateBox.leadingAnchor),
            next.trailingAnchor.constraint(equalTo: footerUpdateBox.trailingAnchor),
            next.centerYAnchor.constraint(equalTo: footerUpdateBox.centerYAnchor)
        ])
        currentFooterUpdateView = next
        lastFooterUpdaterState = state.updaterState
        lastFooterLanguageCode = state.languageCode
        lastFooterAppVersion = state.appVersion
    }

    private func removeAllPeerStackSubviews() {
        for view in peersStack.arrangedSubviews {
            peersStack.removeArrangedSubview(view)
            view.removeFromSuperview()
        }
    }

    private func clearPeerRowsIfNeeded() {
        guard !renderedPeerIDs.isEmpty else { return }
        removeAllPeerStackSubviews()
        peerRowsByID.removeAll()
        renderedPeerIDs.removeAll()
    }

    private func showRegistration(_ peer:DesktopPeer) {
        guard let (id,preference)=model.placement(peer) else{return}
        let ko=AppLanguage.shared.resolvedCode == "ko"
        let panel=NSAlert()
        panel.messageText=peer.name
        let current=model.makeState()
        let service=current.sections[peer.id] == .apps
        var info = peer.issue?.help(platform:peer.directoryPlatform,service:service,korean:ko)
            ?? peer.direction(incoming:current.incomingPeerIDs.contains(peer.id),korean:ko)
        if current.pairedIDs.contains(peer.id) {
            info += ko ? "\n\n일반 등록과 공유용 등록을 함께 표시합니다." : "\n\nGrouped with its VPN registration."
        }
        if !peer.registrationHost.isEmpty { info += "\n\n" + peer.registrationHost.trimmingCharacters(in:CharacterSet(charactersIn:".")) }
        info += ko ? "\n목록 변경은 이 Mac에만 적용됩니다." : "\nChanges only affect the list on this Mac."
        panel.informativeText=info
        let choices=NSPopUpButton(frame:NSRect(x:0,y:0,width:265,height:28))
        choices.addItems(withTitles:DevicePlace.allCases.map { $0 == .hidden ? (ko ? "기기 숨기기":"Hide device") : $0.label(ko) })
        choices.selectItem(at:DevicePlace.allCases.firstIndex(of:preference) ?? 0)
        choices.setAccessibilityLabel(ko ? "목록에 표시할 위치":"List placement")
        panel.accessoryView=choices
        panel.addButton(withTitle:ko ? "저장":"Save")
        panel.addButton(withTitle:ko ? "취소":"Cancel")
        if !peer.available { panel.addButton(withTitle:ko ? "다시 확인":"Refresh") }
        guard let window=view.window else {return}
        panel.beginSheetModal(for:window) { [weak self] response in
            if response == .alertFirstButtonReturn, DevicePlace.allCases.indices.contains(choices.indexOfSelectedItem) {
                self?.model.move(peer,id:id,to:DevicePlace.allCases[choices.indexOfSelectedItem])
            } else if response == .alertThirdButtonReturn {self?.model.refreshPeers()}
        }
    }

    @objc private func toggleSection(_ button:NSButton) {
        guard let raw=button.identifier?.rawValue, let place=DevicePlace(rawValue:raw) else{return}
        if !expandedSections.insert(place).inserted {expandedSections.remove(place)}
        render(model.makeState(),force:true)
    }

    private func syncPeerRows(state: HubState, lang: AppLanguage) {
        let ko=lang.resolvedCode == "ko"
        let sections:[DevicePlace]=[.main,.apps,.hidden]
        let grouped = Dictionary(grouping:state.peers){state.sections[$0.id] ?? .main}
        var newIDs=[lang.resolvedCode]
        var visible=[DesktopPeer]()
        for section in sections {
            guard let peers=grouped[section] else {continue}
            let show=section == .main || expandedSections.contains(section)
            newIDs.append("/\(section.rawValue)/\(peers.count)/\(show)")
            if show {newIDs.append(contentsOf:peers.map(\.id));visible += peers}
        }

        if newIDs != renderedPeerIDs {
            for id in Array(peerRowsByID.keys) where !newIDs.contains(id) {
                peerRowsByID.removeValue(forKey: id)
            }
            removeAllPeerStackSubviews()

            for section in sections {
                guard let peers=grouped[section] else {continue}
                if section != .main {
                    let open=expandedSections.contains(section)
                    if !peersStack.arrangedSubviews.isEmpty { peersStack.addArrangedSubview(HubTheme.makeDivider(alpha:0.45)) }
                    let title=(open ? "▾   " : "▸   ")+section.label(ko)+"   "+String(peers.count)
                    let header=NSButton(title:title,target:self,action:#selector(toggleSection(_:)))
                    header.identifier=NSUserInterfaceItemIdentifier(section.rawValue)
                    header.isBordered=false
                    header.alignment = .left
                    header.contentTintColor = .secondaryLabelColor
                    header.font = .systemFont(ofSize:13,weight:.semibold)
                    header.heightAnchor.constraint(equalToConstant:38).isActive=true
                    header.setAccessibilityLabel(section.label(ko)+" "+String(peers.count))
                    let container=NSView()
                    container.addSubview(header)
                    header.translatesAutoresizingMaskIntoConstraints=false
                    header.pinEdges(to:container,horizontal:16,vertical:2)
                    peersStack.addArrangedSubview(container)
                    if !open {continue}
                }
                for (index, peer) in peers.enumerated() {
                    if index > 0 {
                        peersStack.addArrangedSubview(HubTheme.makeDivider(alpha: 0.45, leadingInset: 62))
                    }
                    let row: PeerRow
                    if let existing = peerRowsByID[peer.id] {
                        row = existing
                    } else {
                        let created = PeerRow(
                            peer: peer,
                            incoming: state.incomingPeerIDs.contains(peer.id),
                            isConnecting: state.connectingPeerIDs.contains(peer.id),
                            isWaking: state.wakingPeerIDs.contains(peer.id),
                            wakeFeedback: state.peerWakeFeedback[peer.id],
                            copiedURL: state.copiedPeerID == peer.id,
                            onConnect: { [weak self] targetPeer in self?.model.connect(to: targetPeer) },
                            onWake: { [weak self] targetPeer in self?.model.wake(peer: targetPeer) },
                            onCopyURL: { [weak self] targetPeer in self?.model.copyPeerURL(targetPeer) },
                            onOpenTroubleshooting: { [weak self] in
                                guard let self else { return }
                                NSWorkspace.shared.open(self.troubleshootingURL())
                            },
                            onFavorite:{ [weak self] in self?.model.toggleFavorite($0) },
                            onDetails:{ [weak self] in self?.showRegistration($0) },
                            onRestore:{ [weak self] peer in
                                guard let self,let (id,_)=self.model.placement(peer) else{return}
                                self.model.move(peer,id:id,to:.automatic)
                            }
                        )
                        peerRowsByID[peer.id] = created
                        row = created
                    }
                    peersStack.addArrangedSubview(row.view)
                }
            }
            renderedPeerIDs = newIDs
        }

        for peer in visible {
            peerRowsByID[peer.id]?.update(
                peer: peer,
                incoming: state.incomingPeerIDs.contains(peer.id),
                isConnecting: state.connectingPeerIDs.contains(peer.id),
                isWaking: state.wakingPeerIDs.contains(peer.id),
                wakeFeedback: state.peerWakeFeedback[peer.id],
                copiedURL: state.copiedPeerID == peer.id,
                pinned: state.favorites.contains(peer.id),
                hidden: state.sections[peer.id] == .hidden,
                paired: state.pairedIDs.contains(peer.id),
                lang: lang
            )
        }
    }

    func naturalContentHeight() -> CGFloat {
        rootView.layoutSubtreeIfNeeded()
        documentView.layoutSubtreeIfNeeded()
        let scrollContentHeight = documentView.fittingSize.height
        let footerHeight = max(44, footerBar.fittingSize.height + 1)
        return scrollContentHeight + HubTheme.titlebarHeight + footerHeight
    }

    private func notifyDesiredHeight() {
        let desired = naturalContentHeight()
        if desired > 0 {
            onDesiredHeight?(desired)
        }
    }

    private func troubleshootingURL() -> URL {
        let map = [
            "zh-Hans": "/zh", "zh-Hant": "/zh-tw", "ja": "/ja", "ko": "/ko",
            "de": "/de", "fr": "/fr", "es": "/es", "pt": "/pt"
        ]
        let prefix = map[AppLanguage.shared.resolvedCode] ?? ""
        _ = prefix // the fork has one English guide
        return URL(string: "https://github.com/Gforce10-design/Alpha-Remote#readme")!
    }

    @objc private func toggleLaunchAtLogin(_ sender: NSButton) {
        let desired = sender.state == .on
        render(model.makeState(), force: true)
        model.setLaunchAtLogin(desired)
    }
}
