package com.reservio.line.service;

import com.reservio.entity.BusinessData;
import com.reservio.entity.UserData;
import com.reservio.exception.NotBusinessAccountException;
import com.reservio.line.config.LineMessagingProperties;
import com.reservio.line.controller.response.LineIntegrationStatusResponse;
import com.reservio.line.entity.BusinessLineChannel;
import com.reservio.line.repo.BusinessLineChannelRepo;
import com.reservio.line.repo.LineCustomerRepo;
import com.reservio.service.UserDataService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

@Service
public class LineRichMenuService {

    private static final Logger log = LoggerFactory.getLogger(LineRichMenuService.class);
    public static final String BOOK_ACTION = "reservio.action=book";
    public static final String MY_RESERVATIONS_ACTION = "reservio.action=my_reservations";
    public static final String AVAILABILITY_ACTION = "reservio.action=availability";
    public static final String LINK_ACCOUNT_ACTION = "reservio.action=link_account";

    private static final int WIDTH = 2500;
    private static final int HEIGHT = 843;
    private static final int PRIMARY_LABEL_SIZE = 124;
    private static final int SECONDARY_LABEL_SIZE = 112;
    private static final int CARD_INSET = 30;
    private static final int CARD_TOP = 54;
    private static final int BADGE_SIZE = 252;
    private static final int ICON_CENTER_Y = 319;
    private static final int LABEL_CENTER_Y = 566;

    // Use the booking flow and account-link colors in frontend/src/styles.css.
    private static final int CANVAS = 0xFAF9F6;
    private static final int SURFACE = 0xFFFEFD;
    private static final int BORDER = 0xDFDBD3;
    private static final int PRIMARY = 0x004C37;
    private static final int PRIMARY_BADGE = 0x0B663E;
    private static final int SOFT_GREEN = 0xEEF5EF;
    private static final int INK = 0x003D2D;
    private static final String WIDTH_KEY = "width";
    private static final String HEIGHT_KEY = "height";
    private static final ZoneId TAIPEI_ZONE_ID = ZoneId.of("Asia/Taipei");
    private static final List<String> UNLINKED_DISPLAY_LABELS = List.of(
            "立即預約",
            "我的預約",
            "綁定 LINE 帳號"
    );
    private static final List<String> LINKED_DISPLAY_LABELS = List.of(
            "立即預約",
            "我的預約",
            "修改我的資料"
    );
    private static final List<String> PREFERRED_FONT_FAMILIES = List.of(
            "Noto Sans CJK TC",
            "Noto Sans TC",
            "PingFang TC",
            "Microsoft JhengHei"
    );

    private final BusinessLineChannelRepo channelRepo;
    private final LineCustomerRepo customerRepo;
    private final UserDataService userDataService;
    private final LineMessagingClient messagingClient;
    private final LineMessagingProperties properties;

    public LineRichMenuService(
            BusinessLineChannelRepo channelRepo,
            LineCustomerRepo customerRepo,
            UserDataService userDataService,
            LineMessagingClient messagingClient,
            LineMessagingProperties properties) {
        this.channelRepo = channelRepo;
        this.customerRepo = customerRepo;
        this.userDataService = userDataService;
        this.messagingClient = messagingClient;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public LineIntegrationStatusResponse getStatus() {
        return toStatus(currentChannel(), null, null);
    }

    @Transactional
    public LineIntegrationStatusResponse testConnection() {
        BusinessLineChannel channel = currentChannel();
        try {
            String displayName = messagingClient.getBotDisplayName(channel);
            channel.setTokenValidatedAt(LocalDateTime.now(TAIPEI_ZONE_ID));

            LineWebhookEndpoint webhook = messagingClient.getWebhookEndpoint(channel);
            String expectedWebhook = webhookUrl(channel);
            boolean webhookReady = webhook.active() && expectedWebhook.equals(webhook.endpoint());
            channel.setWebhookVerifiedAt(webhookReady ? LocalDateTime.now(TAIPEI_ZONE_ID) : null);
            channelRepo.save(channel);

            String webhookMessage;
            if (!webhook.active()) {
                webhookMessage = "LINE Developers Console 尚未啟用 Webhook";
            } else if (!expectedWebhook.equals(webhook.endpoint())) {
                webhookMessage = "LINE Webhook URL 與 Reservio 顯示的網址不一致";
            } else {
                webhookMessage = "Webhook URL 已設定且啟用";
            }
            return toStatus(
                    channel,
                    "Token 有效，官方帳號：" + displayName,
                    webhookMessage
            );
        } catch (LineApiException exception) {
            throw translate(exception);
        }
    }

    @Transactional
    public LineIntegrationStatusResponse provisionRichMenu() {
        BusinessLineChannel channel = currentChannel();
        String oldUnlinkedRichMenuId = channel.getRichMenuId();
        String oldLinkedRichMenuId = channel.getLinkedRichMenuId();
        String newUnlinkedRichMenuId = null;
        String newLinkedRichMenuId = null;
        try {
            newUnlinkedRichMenuId = messagingClient.createRichMenu(
                    channel,
                    unlinkedRichMenuDefinition()
            );
            messagingClient.uploadRichMenuImage(
                    channel,
                    newUnlinkedRichMenuId,
                    renderRichMenuImage(UNLINKED_DISPLAY_LABELS, false)
            );
            newLinkedRichMenuId = messagingClient.createRichMenu(
                    channel,
                    linkedRichMenuDefinition(profileUrl())
            );
            messagingClient.uploadRichMenuImage(
                    channel,
                    newLinkedRichMenuId,
                    renderRichMenuImage(LINKED_DISPLAY_LABELS, true)
            );
            messagingClient.setDefaultRichMenu(channel, newUnlinkedRichMenuId);
            for (var customer : customerRepo.findAllByBusinessIdAndLinkedUserIsNotNull(
                    channel.getBusiness().getId())) {
                messagingClient.linkRichMenuToUser(
                        channel,
                        customer.getLineUserId(),
                        newLinkedRichMenuId
                );
            }
            channel.setRichMenuId(newUnlinkedRichMenuId);
            channel.setLinkedRichMenuId(newLinkedRichMenuId);
            channel.setRichMenuUpdatedAt(LocalDateTime.now(TAIPEI_ZONE_ID));
            channelRepo.save(channel);
            cleanupOldMenu(channel, oldUnlinkedRichMenuId, newUnlinkedRichMenuId);
            cleanupOldMenu(channel, oldLinkedRichMenuId, newLinkedRichMenuId);
            return toStatus(channel, null, null);
        } catch (LineApiException exception) {
            cleanupNewMenu(channel, newUnlinkedRichMenuId);
            cleanupNewMenu(channel, newLinkedRichMenuId);
            throw translate(exception);
        }
    }

    public void assignLinkedMenu(BusinessLineChannel channel, String lineUserId) {
        if (channel.getLinkedRichMenuId() == null || channel.getLinkedRichMenuId().isBlank()) {
            throw new IllegalStateException("尚未建立已綁定 Rich Menu");
        }
        messagingClient.linkRichMenuToUser(
                channel,
                lineUserId,
                channel.getLinkedRichMenuId()
        );
    }

    public void removeLinkedMenu(BusinessLineChannel channel, String lineUserId) {
        messagingClient.unlinkRichMenuFromUser(channel, lineUserId);
    }

    public static Map<String, Object> richMenuDefinition() {
        return unlinkedRichMenuDefinition();
    }

    public static Map<String, Object> unlinkedRichMenuDefinition() {
        int third = WIDTH / 3;
        return Map.of(
                "size", Map.of(WIDTH_KEY, WIDTH, HEIGHT_KEY, HEIGHT),
                "selected", true,
                "name", "Reservio 預約選單（未綁定）",
                "chatBarText", "預約服務",
                "areas", List.of(
                        area(0, third, "立即預約", BOOK_ACTION),
                        area(third, third, "我的預約", MY_RESERVATIONS_ACTION),
                        area(third * 2, WIDTH - third * 2, "綁定 LINE 帳號", LINK_ACCOUNT_ACTION)
                )
        );
    }

    public static Map<String, Object> linkedRichMenuDefinition(String profileUrl) {
        int third = WIDTH / 3;
        return Map.of(
                "size", Map.of(WIDTH_KEY, WIDTH, HEIGHT_KEY, HEIGHT),
                "selected", true,
                "name", "Reservio 預約選單（已綁定）",
                "chatBarText", "預約服務",
                "areas", List.of(
                        area(0, third, "立即預約", BOOK_ACTION),
                        area(third, third, "我的預約", MY_RESERVATIONS_ACTION),
                        uriArea(
                                third * 2,
                                WIDTH - third * 2,
                                "修改我的資料",
                                profileUrl
                        )
                )
        );
    }

    private static Map<String, Object> area(
            int x,
            int width,
            String label,
            String data) {
        return Map.of(
                "bounds", Map.of("x", x, "y", 0, WIDTH_KEY, width, HEIGHT_KEY, HEIGHT),
                "action", Map.of(
                        "type", "postback",
                        "label", label,
                        "data", data,
                        "displayText", label
                )
        );
    }

    private static Map<String, Object> uriArea(
            int x,
            int width,
            String label,
            String uri) {
        return Map.of(
                "bounds", Map.of("x", x, "y", 0, WIDTH_KEY, width, HEIGHT_KEY, HEIGHT),
                "action", Map.of(
                        "type", "uri",
                        "label", label,
                        "uri", uri
                )
        );
    }

    static String preferredFontFamily(Set<String> availableFamilies, Predicate<String> supportsLabels) {
        return PREFERRED_FONT_FAMILIES.stream()
                .filter(availableFamilies::contains)
                .filter(supportsLabels)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Rich Menu 圖片產生失敗：執行環境缺少可顯示選單文字的中文字型"));
    }

    private byte[] renderRichMenuImage(List<String> labels, boolean linked) {
        System.setProperty("java.awt.headless", "true");
        Set<String> availableFamilies = Set.copyOf(Arrays.asList(GraphicsEnvironment
                .getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        String family = preferredFontFamily(availableFamilies, candidate -> {
            Font font = new Font(candidate, Font.BOLD, SECONDARY_LABEL_SIZE);
            return labels.stream().allMatch(label -> font.canDisplayUpTo(label) == -1);
        });

        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setColor(new Color(CANVAS));
            graphics.fillRect(0, 0, WIDTH, HEIGHT);

            int third = WIDTH / 3;
            drawMenuItem(graphics, 0, third, labels.get(0), family, true, LineRichMenuService::drawCalendarPlus);
            drawMenuItem(graphics, third, third, labels.get(1), family, false, LineRichMenuService::drawAppointmentList);
            drawMenuItem(graphics, third * 2, WIDTH - third * 2, labels.get(2), family, false,
                    linked ? LineRichMenuService::drawProfileCard : LineRichMenuService::drawAccountLink);
        } finally {
            graphics.dispose();
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Rich Menu 圖片產生失敗", exception);
        }
    }

    private void drawMenuItem(Graphics2D graphics, int x, int width, String label, String family,
                              boolean primary, Consumer<Graphics2D> drawIcon) {
        int cardX = x + CARD_INSET;
        int cardWidth = width - 2 * CARD_INSET;
        int cardHeight = HEIGHT - 2 * CARD_TOP;
        int centerX = x + width / 2;
        graphics.setColor(new Color(primary ? PRIMARY : SURFACE));
        graphics.fillRoundRect(cardX, CARD_TOP, cardWidth, cardHeight, 96, 96);
        if (!primary) {
            graphics.setStroke(new BasicStroke(6));
            graphics.setColor(new Color(BORDER));
            graphics.drawRoundRect(cardX, CARD_TOP, cardWidth, cardHeight, 96, 96);
        }

        graphics.setColor(new Color(primary ? PRIMARY_BADGE : SOFT_GREEN));
        graphics.fillOval(centerX - BADGE_SIZE / 2, ICON_CENTER_Y - BADGE_SIZE / 2, BADGE_SIZE, BADGE_SIZE);
        graphics.setColor(primary ? Color.WHITE : new Color(INK));
        Graphics2D icon = (Graphics2D) graphics.create();
        try {
            icon.translate(centerX, ICON_CENTER_Y);
            icon.setStroke(new BasicStroke(15, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            drawIcon.accept(icon);
        } finally {
            icon.dispose();
        }

        Font font = new Font(family, Font.BOLD, primary ? PRIMARY_LABEL_SIZE : SECONDARY_LABEL_SIZE);
        FontMetrics metrics = graphics.getFontMetrics(font);
        int maxLabelWidth = cardWidth - 68;
        int labelWidth = metrics.stringWidth(label);
        if (labelWidth > maxLabelWidth) {
            font = font.deriveFont(font.getSize2D() * maxLabelWidth / labelWidth);
            metrics = graphics.getFontMetrics(font);
        }
        var labelBounds = font.createGlyphVector(graphics.getFontRenderContext(), label).getVisualBounds();
        graphics.setFont(font);
        graphics.drawString(label, centerX - metrics.stringWidth(label) / 2,
                (float) (LABEL_CENTER_Y - labelBounds.getCenterY()));
    }

    private static void drawCalendarPlus(Graphics2D icon) {
        icon.drawRoundRect(-75, -58, 150, 130, 24, 24);
        icon.drawLine(-75, -19, 75, -19);
        icon.drawLine(-43, -74, -43, -42);
        icon.drawLine(43, -74, 43, -42);
        icon.drawLine(-27, 26, 27, 26);
        icon.drawLine(0, -1, 0, 53);
    }

    private static void drawAppointmentList(Graphics2D icon) {
        icon.drawRoundRect(-69, -72, 138, 144, 23, 23);
        icon.drawLine(-37, -34, 37, -34);
        icon.drawLine(-37, -2, 37, -2);
        Path2D check = new Path2D.Double();
        check.moveTo(-35, 33);
        check.lineTo(-20, 48);
        check.lineTo(8, 20);
        icon.draw(check);
    }

    private static void drawProfileCard(Graphics2D icon) {
        icon.drawRoundRect(-79, -56, 158, 112, 24, 24);
        icon.drawOval(-50, -33, 34, 34);
        icon.drawArc(-61, 10, 56, 39, 0, 180);
        icon.drawLine(17, -15, 50, -15);
        icon.drawLine(17, 16, 50, 16);
    }

    private static void drawAccountLink(Graphics2D icon) {
        icon.rotate(-Math.PI / 4);
        icon.drawRoundRect(-85, -28, 97, 56, 56, 56);
        icon.drawRoundRect(-12, -28, 97, 56, 56, 56);
        icon.drawLine(-29, 0, 29, 0);
    }

    private LineIntegrationStatusResponse toStatus(
            BusinessLineChannel channel,
            String tokenMessage,
            String webhookMessage) {
        boolean tokenValid = channel.getTokenValidatedAt() != null;
        boolean webhookReady = channel.getWebhookVerifiedAt() != null;
        boolean richMenuReady = channel.getRichMenuId() != null
                && channel.getLinkedRichMenuId() != null
                && channel.getRichMenuUpdatedAt() != null;
        LocalDateTime checkedAt = latest(
                channel.getTokenValidatedAt(),
                channel.getWebhookVerifiedAt(),
                channel.getRichMenuUpdatedAt()
        );
        String resolvedWebhookMessage = webhookMessage;
        if (resolvedWebhookMessage == null) {
            resolvedWebhookMessage = webhookReady ? "Webhook URL 已驗證" : "尚未驗證 Webhook URL";
        }
        String resolvedTokenMessage = tokenMessage;
        if (resolvedTokenMessage == null) {
            resolvedTokenMessage = tokenValid ? "Channel Access Token 已驗證" : "尚未驗證 Token";
        }
        return new LineIntegrationStatusResponse(
                true,
                channel.isEnabled(),
                webhookReady,
                resolvedWebhookMessage,
                tokenValid,
                resolvedTokenMessage,
                richMenuReady,
                richMenuReady ? "Rich Menu 已建立" : "尚未建立 Rich Menu",
                channel.getRichMenuId(),
                checkedAt
        );
    }

    private LocalDateTime latest(LocalDateTime... values) {
        LocalDateTime latest = null;
        for (LocalDateTime value : values) {
            if (value != null && (latest == null || value.isAfter(latest))) {
                latest = value;
            }
        }
        return latest;
    }

    private RuntimeException translate(LineApiException exception) {
        return switch (exception.getError()) {
            case AUTHORIZATION -> new IllegalArgumentException(
                    "Channel Access Token 無效或沒有權限，請重新確認 LINE 設定");
            case RATE_LIMIT -> new IllegalStateException(
                    "LINE API 呼叫次數已達上限，請稍後再試");
            case TIMEOUT -> new IllegalStateException(
                    "LINE API 連線逾時，請稍後再試");
            case OTHER -> new IllegalStateException(
                    "LINE API 操作失敗，請稍後再試");
        };
    }

    private BusinessLineChannel currentChannel() {
        UserData user = userDataService.getCurrentUser();
        BusinessData business = user == null ? null : user.getBusinessData();
        if (business == null) {
            throw new NotBusinessAccountException("用戶為非商家帳號");
        }
        return channelRepo.findByBusinessId(business.getId())
                .orElseThrow(() -> new IllegalStateException("尚未設定 LINE Messaging API"));
    }

    private String webhookUrl(BusinessLineChannel channel) {
        return withoutTrailingSlashes(properties.webhookBaseUrl())
                + "/api/integrations/line/webhook/"
                + channel.getWebhookKey();
    }

    private String profileUrl() {
        return withoutTrailingSlashes(properties.webhookBaseUrl()) + "/profile";
    }

    private String withoutTrailingSlashes(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private void cleanupOldMenu(
            BusinessLineChannel channel,
            String oldRichMenuId,
            String newRichMenuId) {
        if (oldRichMenuId == null || oldRichMenuId.isBlank()
                || oldRichMenuId.equals(newRichMenuId)) {
            return;
        }
        cleanupNewMenu(channel, oldRichMenuId);
    }

    private void cleanupNewMenu(BusinessLineChannel channel, String richMenuId) {
        if (richMenuId == null || richMenuId.isBlank()) {
            return;
        }
        try {
            messagingClient.deleteRichMenu(channel, richMenuId);
        } catch (LineApiException exception) {
            log.warn(
                    "line_rich_menu_cleanup_failed business_id={} error_type={}",
                    channel.getBusiness().getId(),
                    exception.getError()
            );
        }
    }
}
