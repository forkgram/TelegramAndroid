package org.telegram.ui.Components;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.GalleryPhotoPool;
import org.telegram.messenger.R;
import org.telegram.messenger.forkgram.QuickAttachConfig;
import org.telegram.messenger.forkgram.QuickAttachSpoilerGesture;
import org.telegram.messenger.forkgram.QuickAttachTouchGuard;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.spoilers.SpoilerEffect;

import org.telegram.utils.gallery.GalleryAlbum;
import org.telegram.utils.gallery.GallerySnapshot;
import org.telegram.utils.gallery.GalleryStore;

import java.util.ArrayList;
import java.util.List;

public class QuickAttachOverlay extends FrameLayout {
    private final GalleryPhotoPool galleryPhotoPool = new GalleryPhotoPool();
    private final GalleryStore.Listener galleryListener = GalleryStore.weakListener(this,
        (overlay, current, guids) -> overlay.refreshPhotoCards());

    public interface Delegate {
        void onCameraSelected();
        void onPhotoSelected(MediaController.PhotoEntry photoEntry);
        void onSettingsSelected();
        void onDismiss();
    }

    private final Theme.ResourcesProvider resourcesProvider;
    private Delegate delegate;

    private final View dimView;
    private final FrameLayout cancelButton;
    private final ImageView attachIconView;
    private final ImageView cancelIconView;
    private final FrameLayout settingsButton;
    private final int actionBackgroundColor;
    private final int actionIconColor;
    private final int actionActiveIconColor;
    private View originalAttachButton;

    private final List<CardItem> cardItems = new ArrayList<>();
    private final RectF sourceRect = new RectF();

    private final QuickAttachSpoilerGesture<MediaController.PhotoEntry> spoilerGesture = new QuickAttachSpoilerGesture<>();
    private boolean spoilerAllowed;
    private boolean detached;
    private int highlightedIndex = -1;
    private boolean cancelHighlighted = false;
    private boolean settingsHighlighted = false;
    private boolean dismissing = false;
    private boolean presenting = false;
    private boolean tapMode = false;
    private final QuickAttachTouchGuard tapTouchGuard = new QuickAttachTouchGuard();
    private boolean newestFirst = false;

    private final int itemSide;
    private final int itemSpacing;
    private final int hitSlop;
    private final int settingsSide;
    private final int settingsGap;
    private final int spoilerTouchHeight;

    private float settingsDestX;
    private float settingsDestY;
    private float settingsTargetCenterX;
    private float settingsTargetCenterY;
    private QuickAttachTuning.SpringEvaluator settingsSpringX;
    private QuickAttachTuning.SpringEvaluator settingsSpringY;

    private ValueAnimator presentAnimator;
    private ValueAnimator cancelAnimator;

    private static class ActionCircle extends FrameLayout {
        final ImageView icon;
        private int iconTint;

        ActionCircle(Context context, int iconRes, int backgroundColor, int iconColor) {
            super(context);
            View circleBg = new View(context);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(backgroundColor);
            circleBg.setBackground(bg);
            circleBg.setElevation(AndroidUtilities.dp(3));
            addView(circleBg, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

            icon = new ImageView(context);
            icon.setImageResource(iconRes);
            icon.setScaleType(ImageView.ScaleType.CENTER);
            icon.setElevation(AndroidUtilities.dp(3) + 1);
            iconTint = iconColor;
            icon.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.MULTIPLY));
            addView(icon, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        }

        void setIconTint(int color) {
            if (iconTint != color) {
                iconTint = color;
                icon.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.MULTIPLY));
            }
        }
    }

    private static class CardItem {
        final FrameLayout view;
        final BackupImageView imageView;
        final ImageView cameraIconView;
        final View veilView;
        final ImageView playIconView;
        final TextView durationTextView;
        final MediaController.PhotoEntry photoEntry;
        final boolean isCamera;
        final int placeholderIndex;
        MediaController.PhotoEntry boundEntry;
        View spoilerTarget;
        ActionCircle spoilerCircle;
        ValueAnimator spoilerAnimator;
        boolean spoilerVisible;
        boolean spoilerTargetArmed;
        boolean spoilerTargetShown;
        boolean spoilerTargetFits;
        float spoilerIconProgress;

        float destX;
        float destY;
        float targetCenterX;
        float targetCenterY;
        float currentCornerRadius;

        QuickAttachTuning.SpringEvaluator springX;
        QuickAttachTuning.SpringEvaluator springY;

        CardItem(FrameLayout view, BackupImageView imageView, ImageView cameraIconView,
                 View veilView, ImageView playIconView, TextView durationTextView,
                 MediaController.PhotoEntry photoEntry, boolean isCamera, int placeholderIndex) {
            this.view = view;
            this.imageView = imageView;
            this.cameraIconView = cameraIconView;
            this.veilView = veilView;
            this.playIconView = playIconView;
            this.durationTextView = durationTextView;
            this.photoEntry = photoEntry;
            this.isCamera = isCamera;
            this.placeholderIndex = placeholderIndex;
        }

        void setCornerRadius(float radius) {
            currentCornerRadius = radius;
            view.invalidateOutline();
            if (imageView != null) {
                imageView.setRoundRadius((int) radius);
            }
        }
    }

    public QuickAttachOverlay(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;

        itemSide = AndroidUtilities.dp(68);
        itemSpacing = AndroidUtilities.dp(8);
        hitSlop = AndroidUtilities.dp(16);

        dimView = new View(context);
        dimView.setBackgroundColor(0x40000000);
        dimView.setAlpha(0.0f);
        addView(dimView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        cancelButton = new FrameLayout(context);
        int iconColor = Theme.getColor(Theme.key_glass_defaultIcon, resourcesProvider);
        int buttonBgColor = Theme.getColor(Theme.key_chat_messagePanelBackground, resourcesProvider);
        if (buttonBgColor == 0) {
            buttonBgColor = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
        }
        actionBackgroundColor = buttonBgColor;
        actionIconColor = iconColor;
        actionActiveIconColor = Theme.getColor(Theme.key_chat_messagePanelSend, resourcesProvider);

        View circleBg = new View(context);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(buttonBgColor);
        circleBg.setBackground(bg);
        circleBg.setElevation(AndroidUtilities.dp(3));
        cancelButton.addView(circleBg, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        final float iconElevation = AndroidUtilities.dp(3) + 1;

        attachIconView = new ImageView(context);
        attachIconView.setImageResource(R.drawable.msg_input_attach2);
        attachIconView.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.MULTIPLY));
        attachIconView.setScaleType(ImageView.ScaleType.CENTER);
        attachIconView.setElevation(iconElevation);
        cancelButton.addView(attachIconView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        cancelIconView = new ImageView(context);
        cancelIconView.setImageResource(R.drawable.ic_ab_close);
        cancelIconView.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN));
        cancelIconView.setScaleType(ImageView.ScaleType.CENTER);
        cancelIconView.setElevation(iconElevation);
        cancelIconView.setAlpha(0.0f);
        cancelIconView.setScaleX(0.5f);
        cancelIconView.setScaleY(0.5f);
        cancelIconView.setRotation(-90.0f);
        cancelButton.addView(cancelIconView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        addView(cancelButton);

        settingsButton = new ActionCircle(context, R.drawable.msg_settings_old, actionBackgroundColor, actionIconColor);
        settingsSide = AndroidUtilities.dp(31);
        settingsGap = AndroidUtilities.dp(8);
        spoilerTouchHeight = AndroidUtilities.dp(48);
        settingsButton.setContentDescription(LocaleController.getString(R.string.QuickAttach));
        settingsButton.setAlpha(0.0f);
        addView(settingsButton, LayoutHelper.createFrame(settingsSide, settingsSide));
    }

    public void setSpoilerAllowed(boolean allowed) {
        spoilerAllowed = allowed;
    }

    public void setDelegate(Delegate delegate) {
        this.delegate = delegate;
    }

    public void present(View sourceButton, float touchX, float touchY) {
        if (presenting || dismissing) return;
        presenting = true;
        this.originalAttachButton = sourceButton;

        if (sourceButton instanceof ImageView) {
            android.graphics.ColorFilter filter = ((ImageView) sourceButton).getColorFilter();
            if (filter != null) {
                attachIconView.setColorFilter(filter);
                cancelIconView.setColorFilter(filter);
            }
        }

        int[] viewLoc = new int[2];
        sourceButton.getLocationOnScreen(viewLoc);
        int[] myLoc = new int[2];
        getLocationOnScreen(myLoc);

        float btnX = viewLoc[0] - myLoc[0];
        float btnY = viewLoc[1] - myLoc[1];
        int btnW = sourceButton.getWidth();
        int btnH = sourceButton.getHeight();
        if (btnW <= 0) btnW = AndroidUtilities.dp(48);
        if (btnH <= 0) btnH = AndroidUtilities.dp(48);
        sourceRect.set(btnX, btnY, btnX + btnW, btnY + btnH);

        cancelButton.setLayoutParams(new LayoutParams(btnW, btnH));
        cancelButton.setTranslationX(sourceRect.left);
        cancelButton.setTranslationY(sourceRect.top);
        cancelButton.setScaleX(1.0f);
        cancelButton.setScaleY(1.0f);
        cancelButton.setAlpha(1.0f);

        sourceButton.setVisibility(View.INVISIBLE);

        galleryPhotoPool.clear();
        GalleryAlbum album = recentAlbum();

        spoilerGesture.reset();
        for (CardItem item : cardItems) {
            removeView(item.view);
            if (item.spoilerTarget != null) {
                stopSpoilerAnimation(item);
                removeView(item.spoilerTarget);
                removeView(item.spoilerCircle);
            }
        }
        cardItems.clear();

        newestFirst = QuickAttachConfig.newestFirst();

        MediaController.PhotoEntry p0 = recentEntry(album, 0);
        MediaController.PhotoEntry p1 = recentEntry(album, 1);
        MediaController.PhotoEntry p2 = recentEntry(album, 2);

        cardItems.add(createCameraCard());
        if (newestFirst) {
            cardItems.add(createPhotoCard(p0, 1));
            cardItems.add(createPhotoCard(p1, 2));
            cardItems.add(createPhotoCard(p2, 3));
        } else {
            cardItems.add(createPhotoCard(p2, 1));
            cardItems.add(createPhotoCard(p1, 2));
            cardItems.add(createPhotoCard(p0, 3));
        }

        for (CardItem card : cardItems) {
            addView(card.view);
        }
        bringChildToFront(settingsButton);
        bringChildToFront(cancelButton);

        GalleryStore.getInstance().removeListener(galleryListener);
        GalleryStore.getInstance().addListener(galleryListener);
        if (GalleryStore.getInstance().snapshot() == null) {
            GalleryStore.getInstance().load(0);
        }

        int count = cardItems.size();
        int stripWidth = count * itemSide + (count - 1) * itemSpacing;
        int totalWidth = stripWidth + settingsGap + settingsSide;
        int stripBottomGap = AndroidUtilities.dp(14);
        float stripY = sourceRect.top - stripBottomGap - itemSide;
        if (stripY < AndroidUtilities.dp(48)) {
            stripY = sourceRect.bottom + stripBottomGap;
        }

        float targetStartX = sourceRect.right - totalWidth;
        float minX = AndroidUtilities.dp(12);
        int parentW = getWidth();
        if (parentW <= 0) parentW = AndroidUtilities.displaySize.x;
        float maxX = parentW - totalWidth - AndroidUtilities.dp(12);
        float startX = Math.max(minX, Math.min(maxX, targetStartX));

        for (int i = 0; i < count; i++) {
            CardItem card = cardItems.get(i);
            card.destX = startX + i * (itemSide + itemSpacing);
            card.destY = stripY;
            card.targetCenterX = card.destX + itemSide / 2.0f;
            card.targetCenterY = card.destY + itemSide / 2.0f;
            if (!card.isCamera && spoilerAllowed) {
                createSpoilerTarget(card);
            }

            card.springX = new QuickAttachTuning.SpringEvaluator(
                    QuickAttachTuning.xStiffness,
                    QuickAttachTuning.xDamping
            );
            float yDamp = Math.max(0.20f, QuickAttachTuning.yDamping - i * QuickAttachTuning.yOvershootStep);
            card.springY = new QuickAttachTuning.SpringEvaluator(
                    QuickAttachTuning.yStiffness,
                    yDamp
            );

            card.view.setLayoutParams(new LayoutParams(itemSide, itemSide));
            card.view.setTranslationX(sourceRect.centerX() - itemSide / 2.0f);
            card.view.setTranslationY(sourceRect.centerY() + QuickAttachTuning.birthYOffset - itemSide / 2.0f);
            card.view.setScaleX(QuickAttachTuning.birthScale);
            card.view.setScaleY(QuickAttachTuning.birthScale);
            card.view.setAlpha(0.0f);
            card.setCornerRadius(itemSide / 2.0f);
        }

        settingsDestX = startX + stripWidth + settingsGap;
        settingsDestY = stripY + (itemSide - settingsSide) / 2.0f;
        settingsTargetCenterX = settingsDestX + settingsSide / 2.0f;
        settingsTargetCenterY = settingsDestY + settingsSide / 2.0f;
        settingsSpringX = new QuickAttachTuning.SpringEvaluator(
                QuickAttachTuning.xStiffness,
                QuickAttachTuning.xDamping
        );
        settingsSpringY = new QuickAttachTuning.SpringEvaluator(
                QuickAttachTuning.yStiffness,
                QuickAttachTuning.yDamping
        );
        settingsButton.setLayoutParams(new LayoutParams(settingsSide, settingsSide));
        settingsButton.setTranslationX(sourceRect.centerX() - settingsSide / 2.0f);
        settingsButton.setTranslationY(sourceRect.centerY() + QuickAttachTuning.birthYOffset - settingsSide / 2.0f);
        settingsButton.setScaleX(QuickAttachTuning.birthScale);
        settingsButton.setScaleY(QuickAttachTuning.birthScale);
        settingsButton.setAlpha(0.0f);
        settingsButton.setElevation(0);
        settingsHighlighted = false;
        highlightedIndex = -1;
        cancelHighlighted = true;

        dimView.animate().alpha(1.0f).setDuration(120).start();

        attachIconView.animate().scaleX(0.5f).scaleY(0.5f).rotation(90f).alpha(0.0f).setDuration(200).start();
        cancelIconView.animate().scaleX(1.0f).scaleY(1.0f).rotation(0f).alpha(1.0f).setDuration(200).start();

        long animStartTime = SystemClock.uptimeMillis();
        presentAnimator = ValueAnimator.ofFloat(0.0f, 1.0f);
        presentAnimator.setDuration(550);
        presentAnimator.addUpdateListener(animation -> {
            float elapsedSec = (SystemClock.uptimeMillis() - animStartTime) / 1000.0f;
            for (int i = 0; i < cardItems.size(); i++) {
                CardItem card = cardItems.get(i);
                float cardDelay = i * (QuickAttachTuning.staggerMs / 1000.0f);
                float t = elapsedSec - cardDelay;
                if (t < 0.0f) {
                    card.view.setAlpha(0.0f);
                    continue;
                }

                float curCenterX = card.springX.evaluate(sourceRect.centerX(), card.targetCenterX, t);
                float curCenterY = card.springY.evaluate(sourceRect.centerY() + QuickAttachTuning.birthYOffset, card.targetCenterY, t);

                card.view.setTranslationX(curCenterX - itemSide / 2.0f);
                card.view.setTranslationY(curCenterY - itemSide / 2.0f);

                float scale = card.springX.evaluate(QuickAttachTuning.birthScale, 1.0f, t);
                card.view.setScaleX(scale);
                card.view.setScaleY(scale);

                float corner = card.springX.evaluate(itemSide / 2.0f, AndroidUtilities.dp(14), t);
                card.setCornerRadius(corner);

                float alpha = Math.min(1.0f, t / 0.15f);
                card.view.setAlpha(alpha);

                if (card.veilView != null) {
                    float veilAlpha = Math.max(0.0f, 1.0f - t / 0.18f);
                    card.veilView.setAlpha(veilAlpha);
                }
            }

            float settingsDelay = cardItems.size() * (QuickAttachTuning.staggerMs / 1000.0f);
            float settingsT = elapsedSec - settingsDelay;
            if (settingsT < 0.0f) {
                settingsButton.setAlpha(0.0f);
            } else {
                float curCenterX = settingsSpringX.evaluate(sourceRect.centerX(), settingsTargetCenterX, settingsT);
                float curCenterY = settingsSpringY.evaluate(sourceRect.centerY() + QuickAttachTuning.birthYOffset, settingsTargetCenterY, settingsT);
                settingsButton.setTranslationX(curCenterX - settingsSide / 2.0f);
                settingsButton.setTranslationY(curCenterY - settingsSide / 2.0f);
                float scale = settingsSpringX.evaluate(QuickAttachTuning.birthScale, 1.0f, settingsT);
                settingsButton.setScaleX(scale);
                settingsButton.setScaleY(scale);
                settingsButton.setAlpha(Math.min(1.0f, settingsT / 0.15f));
            }
        });
        presentAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                presenting = false;
            }
        });
        presentAnimator.start();

        updateTracking(touchX, touchY);
    }

    private CardItem createCameraCard() {
        Context context = getContext();
        FrameLayout container = new FrameLayout(context);
        container.setElevation(AndroidUtilities.dp(4));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1E2124);
        bg.setCornerRadius(AndroidUtilities.dp(14));
        container.setBackground(bg);

        ImageView cameraIcon = new ImageView(context);
        cameraIcon.setImageResource(R.drawable.camera);
        cameraIcon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
        cameraIcon.setScaleType(ImageView.ScaleType.CENTER);
        container.addView(cameraIcon, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        setupCardOutline(container);
        return new CardItem(container, null, cameraIcon, null, null, null, null, true, 0);
    }

    private CardItem createPhotoCard(MediaController.PhotoEntry entry, int placeholderIndex) {
        Context context = getContext();
        FrameLayout container = new FrameLayout(context);
        container.setElevation(AndroidUtilities.dp(4));

        BackupImageView imageView = new BackupImageView(context) {
            private SpoilerEffect spoilerEffect;

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (hasBlur) {
                    if (blurImageReceiver.getBitmap() == null) {
                        canvas.drawColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
                    }
                    if (spoilerEffect == null) {
                        spoilerEffect = new SpoilerEffect();
                        spoilerEffect.setColor(0x53FFFFFF);
                        spoilerEffect.setParentView(this);
                    }
                    spoilerEffect.setBounds(0, 0, getWidth(), getHeight());
                    spoilerEffect.draw(canvas);
                }
            }
        };
        imageView.setBlurAllowed(true);
        imageView.setAspectFit(false);
        imageView.setRoundRadius(AndroidUtilities.dp(14));
        container.addView(imageView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        applyPhotoImage(imageView, entry, placeholderIndex);

        ImageView playIcon = new ImageView(context);
        playIcon.setImageResource(R.drawable.play_mini_video);
        playIcon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
        container.addView(playIcon, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));

        TextView durationText = new TextView(context);
        durationText.setTextColor(Color.WHITE);
        durationText.setTextSize(10);
        durationText.setShadowLayer(AndroidUtilities.dp(2), 0, AndroidUtilities.dp(1), 0x80000000);
        container.addView(durationText, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM | Gravity.LEFT, 4, 0, 0, 4));

        boolean initialVideo = entry != null && entry.isVideo && !entry.isLivePhoto();
        playIcon.setVisibility(initialVideo ? View.VISIBLE : View.GONE);
        durationText.setVisibility(initialVideo ? View.VISIBLE : View.GONE);
        if (initialVideo) {
            durationText.setText(AndroidUtilities.formatShortDuration(entry.duration));
        }

        View veil = new View(context);
        veil.setBackgroundColor(0x33FFFFFF);
        container.addView(veil, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        setupCardOutline(container);
        CardItem item = new CardItem(container, imageView, null, veil, playIcon, durationText, entry, false, placeholderIndex);
        item.boundEntry = entry;
        return item;
    }

    private boolean canSpoil(CardItem card) {
        return spoilerAllowed && !card.isCamera && card.boundEntry != null
                && card.boundEntry.path != null && card.boundEntry.starsAmount <= 0
                && card.spoilerTargetFits;
    }

    private void createSpoilerTarget(CardItem card) {
        float y = card.destY - hitSlop * 2 - spoilerTouchHeight;
        if (y < 0) {
            y = card.destY + itemSide + hitSlop;
        }
        final View parent = getParent() instanceof View ? (View) getParent() : this;
        final int parentWidth = getWidth() > 0 ? getWidth()
                : parent.getWidth() > 0 ? parent.getWidth() : AndroidUtilities.displaySize.x;
        final int parentHeight = getHeight() > 0 ? getHeight()
                : parent.getHeight() > 0 ? parent.getHeight() : AndroidUtilities.displaySize.y;
        RectF target = new RectF(card.destX, y, card.destX + itemSide, y + spoilerTouchHeight);
        RectF cancelHit = new RectF(sourceRect);
        cancelHit.inset(-hitSlop, -hitSlop);
        card.spoilerTargetFits = target.left >= 0 && target.right <= parentWidth
                && y >= 0 && target.bottom <= parentHeight && !RectF.intersects(target, cancelHit);
        if (!card.spoilerTargetFits) {
            return;
        }

        ActionCircle circle = new ActionCircle(getContext(), R.drawable.msg_spoiler,
                actionBackgroundColor, actionIconColor);
        circle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        circle.setVisibility(View.INVISIBLE);
        circle.setAlpha(0f);
        card.spoilerCircle = circle;
        addView(circle, new LayoutParams(settingsSide, settingsSide));

        View button = new View(getContext()) {
            @Override
            public CharSequence getAccessibilityClassName() {
                return android.widget.Button.class.getName();
            }
        };
        button.setContentDescription(LocaleController.getString(R.string.EnablePhotoSpoiler));
        button.setFocusable(true);
        button.setVisibility(View.INVISIBLE);
        button.setOnClickListener(v -> {
            if (tapMode && !dismissing && card.spoilerTargetShown && canSpoil(card)) {
                final int index = cardItems.indexOf(card);
                spoilerGesture.select(index, card.boundEntry);
                if (spoilerGesture.arm(index, card.boundEntry)) {
                    updateSpoilerTargets();
                    dismissWithSelection(card, true);
                }
            }
        });
        card.spoilerTarget = button;
        addView(button, new LayoutParams(itemSide, spoilerTouchHeight));
        button.setTranslationX(card.destX);
        button.setTranslationY(y);
    }

    private void stopSpoilerAnimation(CardItem card) {
        if (card.spoilerAnimator != null) {
            ValueAnimator previous = card.spoilerAnimator;
            card.spoilerAnimator = null;
            previous.cancel();
        }
    }

    private void animateSpoilerTarget(CardItem card, boolean visible, boolean armed, int delay) {
        if (card.spoilerTarget == null || card.spoilerTargetShown == visible && card.spoilerTargetArmed == armed) {
            return;
        }
        card.spoilerTargetShown = visible;
        card.spoilerTargetArmed = armed;
        final View button = card.spoilerTarget;
        final ActionCircle circle = card.spoilerCircle;
        stopSpoilerAnimation(card);

        final float photoX = card.view.getTranslationX() + (itemSide - settingsSide) / 2f;
        final float photoY = card.view.getTranslationY() + (itemSide - settingsSide) / 2f;
        final float targetX = button.getTranslationX() + (itemSide - settingsSide) / 2f;
        final float targetY = button.getTranslationY() + (spoilerTouchHeight - settingsSide) / 2f;
        if (visible) {
            button.setVisibility(View.VISIBLE);
            if (circle.getVisibility() != View.VISIBLE) {
                circle.setVisibility(View.VISIBLE);
                circle.setTranslationX(photoX);
                circle.setTranslationY(photoY);
                circle.setScaleX(QuickAttachTuning.birthScale);
                circle.setScaleY(QuickAttachTuning.birthScale);
                circle.setAlpha(0f);
                card.spoilerIconProgress = 0f;
                circle.setIconTint(actionIconColor);
            }
            bringChildToFront(circle);
            bringChildToFront(button);
        } else {
            button.setVisibility(View.INVISIBLE);
            if (circle.getVisibility() != View.VISIBLE) {
                return;
            }
        }

        final float startX = circle.getTranslationX();
        final float startY = circle.getTranslationY();
        final float startScale = circle.getScaleX();
        final float startAlpha = circle.getAlpha();
        final float startIcon = card.spoilerIconProgress;
        final float endX = visible ? targetX : photoX;
        final float endY = visible ? targetY : photoY;
        final float endScale = visible ? (armed ? 1.18f : 1f) : QuickAttachTuning.birthScale;
        final float endAlpha = visible ? 1f : 0f;
        final float endIcon = armed ? 1f : 0f;
        final QuickAttachTuning.SpringEvaluator springX = new QuickAttachTuning.SpringEvaluator(
                QuickAttachTuning.xStiffness, QuickAttachTuning.xDamping);
        final QuickAttachTuning.SpringEvaluator springY = new QuickAttachTuning.SpringEvaluator(
                QuickAttachTuning.yStiffness, QuickAttachTuning.yDamping);
        circle.setElevation(AndroidUtilities.dp(armed ? 12 : 0));
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        card.spoilerAnimator = animator;
        animator.setStartDelay(delay);
        animator.setDuration(visible ? 400 : 180);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(animation -> {
            float t = animation.getCurrentPlayTime() / 1000f;
            float alphaT = Math.min(1f, t / 0.15f);
            circle.setTranslationX(springX.evaluate(startX, endX, t));
            circle.setTranslationY(springY.evaluate(startY, endY, t));
            float scale = springX.evaluate(startScale, endScale, t);
            circle.setScaleX(scale);
            circle.setScaleY(scale);
            circle.setAlpha(startAlpha + (endAlpha - startAlpha) * alphaT);
            card.spoilerIconProgress = startIcon + (endIcon - startIcon) * alphaT;
            circle.setIconTint(ColorUtils.blendARGB(actionIconColor, actionActiveIconColor, card.spoilerIconProgress));
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (card.spoilerAnimator != animation) {
                    return;
                }
                card.spoilerAnimator = null;
                circle.setTranslationX(endX);
                circle.setTranslationY(endY);
                circle.setScaleX(endScale);
                circle.setScaleY(endScale);
                circle.setAlpha(endAlpha);
                card.spoilerIconProgress = endIcon;
                circle.setIconTint(armed ? actionActiveIconColor : actionIconColor);
                if (!visible) {
                    circle.setVisibility(View.INVISIBLE);
                }
            }
        });
        animator.start();
    }

    private boolean overSpoilerTarget(CardItem card, float x, float y) {
        if (!canSpoil(card) || card.spoilerTarget == null || !card.spoilerTargetShown) {
            return false;
        }
        final View button = card.spoilerTarget;
        return x >= button.getTranslationX() && x < button.getTranslationX() + itemSide
                && y >= button.getTranslationY() && y < button.getTranslationY() + spoilerTouchHeight;
    }

    private void updateSpoilerTargets() {
        for (int i = 0; i < cardItems.size(); i++) {
            CardItem card = cardItems.get(i);
            final boolean current = spoilerGesture.getIndex() == i && !spoilerGesture.getInvalid();
            final boolean armed = current && spoilerGesture.getArmed() && canSpoil(card);
            if (card.imageView != null && card.spoilerVisible != armed) {
                card.spoilerVisible = armed;
                card.imageView.setHasBlur(armed);
                card.imageView.invalidate();
            }
            if (card.spoilerTarget != null) {
                final boolean visible = canSpoil(card) && !dismissing
                        && !spoilerGesture.getInvalid() && (tapMode && !spoilerGesture.getArmed() || current);
                final int delay = visible && !card.spoilerTargetShown && tapMode && !armed
                        ? Math.max(0, i - 1) * QuickAttachTuning.staggerMs : 0;
                animateSpoilerTarget(card, visible, armed, delay);
            }
        }
    }

    private float[] localTouch(float rawX, float rawY) {
        int[] location = new int[2];
        getLocationOnScreen(location);
        return new float[] {rawX - location[0], rawY - location[1]};
    }

    private void applyPhotoImage(BackupImageView imageView, MediaController.PhotoEntry entry, int placeholderIndex) {
        if (entry == null) {
            imageView.setImageDrawable(createPlaceholderDrawable(placeholderIndex));
        } else if (entry.coverPath != null) {
            imageView.setImage(entry.coverPath, null, Theme.chat_attachEmptyDrawable);
        } else if (entry.thumbPath != null) {
            imageView.setImage(entry.thumbPath, null, Theme.chat_attachEmptyDrawable);
        } else if (entry.path != null) {
            if (entry.isVideo && !entry.isLivePhoto()) {
                imageView.setImage("vthumb://" + entry.imageId + ":" + entry.path, null, Theme.chat_attachEmptyDrawable);
            } else {
                imageView.setOrientation(entry.orientation, entry.invert, true);
                imageView.setImage("thumb://" + entry.imageId + ":" + entry.path, null, Theme.chat_attachEmptyDrawable);
            }
        } else {
            imageView.setImageDrawable(createPlaceholderDrawable(placeholderIndex));
        }
    }

    private void setupCardOutline(FrameLayout container) {
        container.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                float rad = AndroidUtilities.dp(14);
                for (CardItem c : cardItems) {
                    if (c.view == view) {
                        rad = c.currentCornerRadius;
                        break;
                    }
                }
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), rad);
            }
        });
        container.setClipToOutline(true);
    }

    private Drawable createPlaceholderDrawable(int index) {
        int[][] colors = new int[][] {
            {0xFFFFBE87, 0xFFF2736B},
            {0xFF8CCCFC, 0xFF4D82F2},
            {0xFFB8F2B2, 0xFF47B878},
            {0xFFEDBFF9, 0xFFA866F0}
        };
        int[] pair = colors[index % colors.length];
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, pair);
        gd.setCornerRadius(AndroidUtilities.dp(14));
        return gd;
    }

    private GalleryAlbum recentAlbum() {
        GallerySnapshot snapshot = GalleryStore.getInstance().snapshot();
        if (snapshot == null) {
            return null;
        }
        return snapshot.allPhotos != null ? snapshot.allPhotos : snapshot.allMedia;
    }

    private MediaController.PhotoEntry recentEntry(GalleryAlbum album, int index) {
        return album != null && index >= 0 && index < album.items.length
            ? galleryPhotoPool.get(album.items[index]) : null;
    }

    private void refreshPhotoCards() {
        if (dismissing || cardItems.isEmpty()) {
            return;
        }
        galleryPhotoPool.clear();
        GalleryAlbum album = recentAlbum();

        for (int slot = 1; slot < cardItems.size(); slot++) {
            CardItem card = cardItems.get(slot);
            if (card.isCamera || card.imageView == null) {
                continue;
            }
            int photoIndex = newestFirst ? slot - 1 : cardItems.size() - 1 - slot;
            MediaController.PhotoEntry entry = recentEntry(album, photoIndex);
            if (sameEntry(entry, card.boundEntry)) {
                continue;
            }
            spoilerGesture.rebind(slot, entry);
            applyPhotoImage(card.imageView, entry, card.placeholderIndex);
            card.boundEntry = entry;
            if (card.playIconView != null) {
                card.playIconView.setVisibility(entry != null && entry.isVideo && !entry.isLivePhoto() ? View.VISIBLE : View.GONE);
            }
            if (card.durationTextView != null) {
                if (entry != null && entry.isVideo && !entry.isLivePhoto()) {
                    card.durationTextView.setText(AndroidUtilities.formatShortDuration(entry.duration));
                    card.durationTextView.setVisibility(View.VISIBLE);
                } else {
                    card.durationTextView.setVisibility(View.GONE);
                }
            }
        }
        updateSpoilerTargets();
    }

    private static boolean sameEntry(MediaController.PhotoEntry a, MediaController.PhotoEntry b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.imageId == b.imageId && a.dateTaken == b.dateTaken
                && a.isVideo == b.isVideo && a.width == b.width && a.height == b.height
                && a.size == b.size && a.duration == b.duration && a.orientation == b.orientation
                && TextUtils.equals(a.path, b.path)
                && TextUtils.equals(a.thumbPath, b.thumbPath)
                && TextUtils.equals(a.coverPath, b.coverPath);
    }

    public void updateTracking(float rawX, float rawY) {
        if (dismissing) return;
        final float[] touch = localTouch(rawX, rawY);
        float x = touch[0];
        float y = touch[1];

        final int candidate = spoilerGesture.getIndex();
        if (candidate >= 0 && candidate < cardItems.size()) {
            CardItem card = cardItems.get(candidate);
            if (overSpoilerTarget(card, x, y) && spoilerGesture.arm(candidate, card.boundEntry)) {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            }
        }

        int newIndex = -1;
        for (int i = 0; i < cardItems.size(); i++) {
            CardItem card = cardItems.get(i);
            if (x >= card.destX - hitSlop && x <= card.destX + itemSide + hitSlop &&
                y >= card.destY - hitSlop * 2 && y <= card.destY + itemSide + hitSlop) {
                newIndex = i;
                break;
            }
        }

        RectF cancelHit = new RectF(sourceRect);
        cancelHit.inset(-hitSlop, -hitSlop);
        boolean overSettings = newIndex == -1
                && x >= settingsDestX - hitSlop && x <= settingsDestX + settingsSide + hitSlop
                && y >= settingsDestY - hitSlop * 2 && y <= settingsDestY + settingsSide + hitSlop;
        boolean overCancel = (newIndex == -1 && !overSettings && cancelHit.contains(x, y));

        if (spoilerGesture.getArmed() || spoilerGesture.getInvalid()) {
            newIndex = spoilerGesture.getInvalid() ? -1 : spoilerGesture.getIndex();
            overSettings = false;
            overCancel = false;
        } else if (newIndex != -1) {
            CardItem card = cardItems.get(newIndex);
            spoilerGesture.select(newIndex, canSpoil(card) ? card.boundEntry : null);
        } else if (overSettings || overCancel) {
            spoilerGesture.reset();
        }
        updateSpoilerTargets();

        if (newIndex != highlightedIndex) {
            highlightedIndex = newIndex;
            if (newIndex != -1) {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            }
            for (int i = 0; i < cardItems.size(); i++) {
                CardItem card = cardItems.get(i);
                boolean hl = (i == highlightedIndex);
                card.view.animate()
                        .scaleX(hl ? 1.18f : 1.0f)
                        .scaleY(hl ? 1.18f : 1.0f)
                        .setDuration(180)
                        .setInterpolator(CubicBezierInterpolator.EASE_OUT)
                        .start();
                card.view.setElevation(AndroidUtilities.dp(hl ? 12 : 4));
                if (hl) {
                    bringChildToFront(card.view);
                }
            }
        }

        if (overSettings != settingsHighlighted) {
            settingsHighlighted = overSettings;
            if (overSettings) {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            }
            settingsButton.animate()
                    .scaleX(overSettings ? 1.18f : 1.0f)
                    .scaleY(overSettings ? 1.18f : 1.0f)
                    .setDuration(150)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT)
                    .start();
            settingsButton.setElevation(AndroidUtilities.dp(overSettings ? 12 : 0));
        }

        if (overCancel != cancelHighlighted) {
            cancelHighlighted = overCancel;
            if (overCancel) {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            }
            cancelButton.animate()
                    .scaleX(overCancel ? 1.2f : 1.0f)
                    .scaleY(overCancel ? 1.2f : 1.0f)
                    .setDuration(150)
                    .start();
        }
    }

    public void finishTracking(float rawX, float rawY) {
        if (dismissing) return;
        updateTracking(rawX, rawY);
        if (spoilerGesture.getArmed() || spoilerGesture.getInvalid()) {
            final int index = spoilerGesture.getIndex();
            final float[] touch = localTouch(rawX, rawY);
            if (index >= 0 && index < cardItems.size()) {
                CardItem selected = cardItems.get(index);
                if (spoilerGesture.canCommit(index, selected.boundEntry,
                        overSpoilerTarget(selected, touch[0], touch[1]))) {
                    dismissWithSelection(selected, true);
                    return;
                }
            }
            dismissCancel();
        } else if (highlightedIndex != -1) {
            CardItem selected = cardItems.get(highlightedIndex);
            dismissWithSelection(selected, false);
        } else if (settingsHighlighted) {
            dismissToSettings();
        } else {
            tapMode = true;
            spoilerGesture.reset();
            updateSpoilerTargets();
            cancelHighlighted = false;
            cancelButton.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(150)
                    .start();
        }
    }

    public boolean isTapTouchActive() {
        return tapMode && tapTouchGuard.getActive();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (!tapMode && !tapTouchGuard.getCancelled()) {
            return super.dispatchTouchEvent(event);
        }
        int action = event.getActionMasked();
        final int pointerCount = event.getPointerCount();
        final boolean accepted = tapTouchGuard.accept(action, pointerCount,
                pointerCount > 0 ? event.getPointerId(0) : -1);
        if (!accepted || !tapMode) {
            if (tapMode) {
                tapMode = false;
                cancelTracking();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            tapMode = false;
            cancelTracking();
            return true;
        }
        float x = event.getX();
        float y = event.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            spoilerGesture.reset();
            for (int i = 0; i < cardItems.size(); i++) {
                CardItem card = cardItems.get(i);
                if (overSpoilerTarget(card, x, y)) {
                    spoilerGesture.select(i, card.boundEntry);
                    spoilerGesture.arm(i, card.boundEntry);
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    break;
                }
            }
            updateSpoilerTargets();
            return true;
        }
        if (action != MotionEvent.ACTION_UP) {
            return true;
        }
        tapMode = false;
        if (spoilerGesture.getArmed() || spoilerGesture.getInvalid()) {
            final int index = spoilerGesture.getIndex();
            if (index >= 0 && index < cardItems.size()) {
                CardItem card = cardItems.get(index);
                if (spoilerGesture.canCommit(index, card.boundEntry, overSpoilerTarget(card, x, y))) {
                    dismissWithSelection(card, true);
                    return true;
                }
            }
            dismissCancel();
            return true;
        }
        CardItem hit = null;
        for (CardItem card : cardItems) {
            if (x >= card.destX - hitSlop && x <= card.destX + itemSide + hitSlop &&
                y >= card.destY - hitSlop * 2 && y <= card.destY + itemSide + hitSlop) {
                hit = card;
                break;
            }
        }
        if (hit != null) {
            highlightedIndex = cardItems.indexOf(hit);
            dismissWithSelection(hit, false);
            return true;
        }
        boolean overSettings = x >= settingsDestX - hitSlop && x <= settingsDestX + settingsSide + hitSlop &&
                y >= settingsDestY - hitSlop * 2 && y <= settingsDestY + settingsSide + hitSlop;
        if (overSettings) {
            dismissToSettings();
        } else {
            dismissCancel();
        }
        return true;
    }

    public void cancelTracking() {
        if (dismissing) return;
        dismissCancel();
    }

    private void dismissWithSelection(CardItem selected, boolean spoiler) {
        if (dismissing || (spoiler && !canSpoil(selected))) {
            return;
        }
        final MediaController.PhotoEntry entry = selected.boundEntry == null ? null : selected.boundEntry.clone();
        if (!selected.isCamera && entry == null) {
            dismissCancel();
            return;
        }
        if (entry != null) {
            entry.hasSpoiler = spoiler;
            entry.isChatPreviewSpoilerRevealed = false;
            entry.isAttachSpoilerRevealed = false;
        }
        dismissing = true;
        hideSpoilerTargets();
        if (presentAnimator != null) {
            presentAnimator.cancel();
        }
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        dimView.animate().alpha(0.0f).setDuration(180).start();
        morphToAttach();

        for (CardItem card : cardItems) {
            if (card != selected) {
                card.view.animate()
                        .alpha(0.0f)
                        .scaleX(0.85f)
                        .scaleY(0.85f)
                        .setDuration(120)
                        .start();
            }
        }
        settingsButton.animate()
                .alpha(0.0f)
                .scaleX(0.85f)
                .scaleY(0.85f)
                .setDuration(120)
                .start();

        selected.view.animate()
                .scaleX(0.85f)
                .scaleY(0.85f)
                .alpha(0.0f)
                .setDuration(220)
                .setInterpolator(CubicBezierInterpolator.EASE_IN)
                .withEndAction(() -> {
                    if (detached) return;
                    final Delegate currentDelegate = delegate;
                    cleanupAndRemove();
                    if (selected.isCamera) {
                        if (currentDelegate != null) currentDelegate.onCameraSelected();
                    } else if (currentDelegate != null) {
                        currentDelegate.onPhotoSelected(entry);
                    }
                })
                .start();
    }

    private void dismissToSettings() {
        dismissCancel(true);
    }

    private void dismissCancel() {
        dismissCancel(false);
    }

    private void hideSpoilerTargets() {
        for (CardItem card : cardItems) {
            animateSpoilerTarget(card, false, false, 0);
        }
    }

    private void dismissCancel(boolean openSettings) {
        dismissing = true;
        hideSpoilerTargets();
        if (presentAnimator != null) {
            presentAnimator.cancel();
        }
        dimView.animate().alpha(0.0f).setDuration(200).start();
        morphToAttach();

        long cancelStartTime = SystemClock.uptimeMillis();
        cancelAnimator = ValueAnimator.ofFloat(0.0f, 1.0f);
        cancelAnimator.setDuration(400);

        final float birthCenterX = sourceRect.centerX();
        final float birthCenterY = sourceRect.centerY() + QuickAttachTuning.birthYOffset;

        cancelAnimator.addUpdateListener(animation -> {
            float elapsedSec = (SystemClock.uptimeMillis() - cancelStartTime) / 1000.0f;
            for (int i = 0; i < cardItems.size(); i++) {
                CardItem card = cardItems.get(i);
                float cardDelay = (cardItems.size() - 1 - i) * (QuickAttachTuning.staggerMs / 1000.0f);
                float t = elapsedSec - cardDelay;
                if (t < 0.0f) continue;

                float curCenterX = card.springY.evaluate(card.targetCenterX, birthCenterX, t);
                float curCenterY = card.springX.evaluate(card.targetCenterY, birthCenterY, t);

                card.view.setTranslationX(curCenterX - itemSide / 2.0f);
                card.view.setTranslationY(curCenterY - itemSide / 2.0f);

                float scale = card.springX.evaluate(1.0f, QuickAttachTuning.birthScale, t);
                card.view.setScaleX(scale);
                card.view.setScaleY(scale);

                float corner = card.springX.evaluate(AndroidUtilities.dp(14), itemSide / 2.0f, t);
                card.setCornerRadius(corner);

                float alpha = Math.max(0.0f, 1.0f - t / 0.12f);
                card.view.setAlpha(alpha);
            }

            if (settingsSpringX != null && settingsSpringY != null) {
                float curCenterX = settingsSpringX.evaluate(settingsTargetCenterX, birthCenterX, elapsedSec);
                float curCenterY = settingsSpringY.evaluate(settingsTargetCenterY, birthCenterY, elapsedSec);
                settingsButton.setTranslationX(curCenterX - settingsSide / 2.0f);
                settingsButton.setTranslationY(curCenterY - settingsSide / 2.0f);
                float scale = settingsSpringX.evaluate(1.0f, QuickAttachTuning.birthScale, elapsedSec);
                settingsButton.setScaleX(scale);
                settingsButton.setScaleY(scale);
                settingsButton.setAlpha(Math.max(0.0f, 1.0f - elapsedSec / 0.12f));
            }
        });

        cancelAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (detached) return;
                final Delegate currentDelegate = delegate;
                cleanupAndRemove();
                if (openSettings && currentDelegate != null) {
                    currentDelegate.onSettingsSelected();
                }
            }
        });
        cancelAnimator.start();
    }

    private void morphToAttach() {
        attachIconView.animate().scaleX(1.0f).scaleY(1.0f).rotation(0f).alpha(1.0f).setDuration(200).start();
        cancelIconView.animate().scaleX(0.5f).scaleY(0.5f).rotation(-90f).alpha(0.0f).setDuration(200).start();
        cancelButton.animate().scaleX(1.0f).scaleY(1.0f).setDuration(200).start();
    }

    private void releaseSpoilerPreviews() {
        for (CardItem card : cardItems) {
            stopSpoilerAnimation(card);
            if (card.spoilerTarget != null) {
                card.spoilerTargetShown = false;
                card.spoilerTargetArmed = false;
                card.spoilerTarget.setVisibility(View.INVISIBLE);
                card.spoilerCircle.setVisibility(View.INVISIBLE);
            }
            if (card.imageView != null && card.spoilerVisible) {
                card.spoilerVisible = false;
                card.imageView.setHasBlur(false);
            }
        }
        spoilerGesture.reset();
    }

    private void cleanupAndRemove() {
        releaseSpoilerPreviews();
        GalleryStore.getInstance().removeListener(galleryListener);
        if (originalAttachButton != null) {
            originalAttachButton.setVisibility(View.VISIBLE);
        }
        if (getParent() instanceof ViewGroup) {
            ((ViewGroup) getParent()).removeView(this);
        }
        if (delegate != null) {
            delegate.onDismiss();
        }
    }

    public void detach() {
        detached = true;
        dismissing = true;
        presenting = false;
        releaseSpoilerPreviews();
        GalleryStore.getInstance().removeListener(galleryListener);
        if (originalAttachButton != null) {
            originalAttachButton.setVisibility(View.VISIBLE);
            originalAttachButton = null;
        }
    }
}
