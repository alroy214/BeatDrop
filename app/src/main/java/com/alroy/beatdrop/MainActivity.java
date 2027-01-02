package com.alroy.beatdrop;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.text.InputType;
import android.widget.LinearLayout;
import android.view.View;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Home + Event. Tap a video to choose recipients; a mark is not a send instruction. */
public class MainActivity extends AppCompatActivity {
    private static final int VIDEO_PERMISSION = 21;
    private static final String MARKED_ONLY_STATE = "localVideoMarkedOnly";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService thumbnails = Executors.newSingleThreadExecutor();
    private final Map<String, android.graphics.Bitmap> thumbnailCache = new HashMap<>();
    // A clip can have two cards on Home (Needs recipients and Recent
    // videos), each with its own mark checkbox. Every rendered copy is
    // registered here so toggling one copy syncs the other in place;
    // without this the untouched copy kept its old checked state, so a
    // clip unmarked in one section still looked marked in the other
    // (and tapping that stale copy re-marked instead of unmarking).
    private final Map<String, List<com.google.android.material.checkbox.MaterialCheckBox>>
            markBoxes = new HashMap<>();
    private boolean syncingMarks;
    private int thumbnailGeneration;
    private List<LocalMedia.Clip> clips = List.of();
    private List<LocalMedia.Clip> shownClips = List.of();
    private VideoSelection selection;
    private MarkStore marks;
    private RecipientStore recipients;
    private androidx.appcompat.app.AlertDialog assignedDialog;
    private PhotosLinkStore photosLinks;
    private EventStore events;
    private boolean eventOnly;
    private boolean pendingEventReview;
    private String pendingClipId;
    private String pendingClipName;
    private Boolean pendingBacklogMode;
    private List<LocalMedia.Clip> allClips = List.of();
    private LinearLayout needsRows, recentRows, homeEmpty;
    private TextView heroTitle, heroBody;
    private Button heroOne, heroPersistent, heroStop, heroCamera;
    private View homeNotificationNotice;
    private Button eventOne, eventPersistent, eventStop;
    private com.google.android.material.checkbox.MaterialCheckBox markedOnly;
    private com.google.android.material.checkbox.MaterialCheckBox eventOnlyCheck;
    private Button showAllVideos;
    private TextView status;
    private Button share, clear, clearUnavailable, refresh;
    private TextView markedUnavailable;
    private LinearLayout markedBar;
    private Button byRecipient;
    private Button markedAction;
    private boolean busy, loadedFullLibrary;
    private int generation;
    private Object pendingLibraryShare;
    private static final int EVENT_NOTIFICATION_PERMISSION = 23;
    private LinearLayout libraryPage, eventPage;
    private com.google.android.material.bottomnavigation.BottomNavigationView navigation;
    private TextView pageTitle;
    private int page=BeatDropNavigation.HOME;
    private int activeTab=BeatDropNavigation.HOME;
    private LinearLayout primaryTabs;
    private android.widget.FrameLayout secondaryTabs;
    private androidx.activity.OnBackPressedCallback tabBack;
    private int pendingDestination;
    private String appliedAppearance;
    private Button eventNotificationButton;
    private Button eventVideoAccess;
    private TextView eventSummary;
    private LinearLayout eventTier;
    private String photosOperationVideo;
    private String photosOperationName;

    @Override public void onCreate(Bundle state) {
        new Appearance(this).apply(this);
        super.onCreate(state);
        // Make the camera-button provider reachable to the two camera
        // apps (package visibility otherwise hides it); see
        // CameraEventProvider. No-op when a camera is absent.
        if (!BuildConfig.STORE) CameraEventProvider.grantToCameras(this);
        BeatDropNavigation.useFixedTransitions(this);
        appliedAppearance=appearanceKey();
        pendingDestination=destination(getIntent());
        pendingEventReview=EventMonitorService.REVIEW.equals(getIntent().getAction());
        readClipIntent(getIntent());
        if(state!=null) {
            page=state.getInt("mainPage",BeatDropNavigation.HOME);
            activeTab=state.getInt("activeTab",page);
            if(pendingDestination==0)pendingDestination=state.getInt("pendingDestination",0);
            pendingEventReview |= state.getBoolean("pendingEventReview");
            if(pendingClipId==null) {
                pendingClipId=state.getString("pendingClipId");
                pendingClipName=state.getString("pendingClipName");
            }
            if(state.containsKey("pendingBacklogMode"))
                pendingBacklogMode=state.getBoolean("pendingBacklogMode");
        }
        if (EventTileService.OPEN_EVENT.equals(getIntent().getAction()))
            pendingDestination = BeatDropNavigation.HOME;
        if (activeTab==BeatDropNavigation.BACKLOG) {
            activeTab=BeatDropNavigation.QUEUE; pendingBacklogMode=true;
        }
        if (pendingDestination==BeatDropNavigation.BACKLOG) {
            pendingDestination=BeatDropNavigation.QUEUE; pendingBacklogMode=true;
        }
        getIntent().setAction(null);
        marks = new MarkStore(this);
        recipients = new RecipientStore(this);
        photosLinks = new PhotosLinkStore(this);
        events = new EventStore(this);
        eventOnly = EventSession.restoreEventOnly(events.active(),
                state == null ? null : state.getBoolean("eventOnly", true));
        selection = marks.load();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = MaterialUi.dp(this,16);
        BeatDropNavigation.insets(root);
        LinearLayout top = MaterialUi.column(this);
        top.setPaddingRelative(pad,MaterialUi.dp(this,8),pad,MaterialUi.dp(this,12));
        pageTitle=MaterialUi.pageHeader(top,0);
        primaryTabs = MaterialUi.column(this);
        primaryTabs.addView(top);
        android.widget.FrameLayout pages = new android.widget.FrameLayout(this);
        pages.setPaddingRelative(pad,0,pad,MaterialUi.dp(this,8));
        primaryTabs.addView(pages,new LinearLayout.LayoutParams(-1,0,1));
        root.addView(primaryTabs,new LinearLayout.LayoutParams(-1,0,1));
        secondaryTabs=new android.widget.FrameLayout(this);
        secondaryTabs.setId(R.id.beatdrop_tab_content);
        root.addView(secondaryTabs,new LinearLayout.LayoutParams(-1,0,1));
        libraryPage = MaterialUi.column(this); eventPage = MaterialUi.column(this);
        ScrollView homeScroll=new ScrollView(this); homeScroll.setFillViewport(true);
        homeScroll.addView(libraryPage,new ScrollView.LayoutParams(-1,-2));
        pages.addView(homeScroll,new android.widget.FrameLayout.LayoutParams(-1,-1));
        libraryPage.setTag(homeScroll);
        ScrollView eventScroll=new ScrollView(this);
        eventScroll.setFillViewport(true);
        eventScroll.addView(eventPage,new ScrollView.LayoutParams(-1,-2));
        pages.addView(eventScroll,new android.widget.FrameLayout.LayoutParams(-1,-1));
        eventPage.setTag(eventScroll);
        buildEventPage();
        buildHomePage(state);
        // Sticky next action: marking a video must immediately show where
        // to press next, without scrolling to the marked card.
        markedBar=new LinearLayout(this);
        int barPad=MaterialUi.dp(this,16);
        markedBar.setPaddingRelative(barPad,MaterialUi.dp(this,8),barPad,MaterialUi.dp(this,8));
        markedBar.setOrientation(LinearLayout.VERTICAL);
        markedUnavailable=new TextView(this); MaterialUi.secondary(markedUnavailable);
        markedBar.addView(markedUnavailable);
        clearUnavailable=outlinedAction(R.string.clear_unavailable_marks,this::confirmClearUnavailable);
        markedBar.addView(clearUnavailable,MaterialUi.spaced(this,4));
        // One action row only: Choose recipients is the next step, Clear
        // beside it. Share marked / Share by recipient duplicated that
        // choice and stacked three rows under it.
        LinearLayout markedActions=new LinearLayout(this);
        markedBar.addView(markedActions,MaterialUi.spaced(this,4));
        markedAction=actionButton(R.string.choose_recipients,this::chooseMarkedRecipients);
        clear=outlinedAction(R.string.clear_marks,this::confirmClear);
        share=outlinedAction(R.string.share_marked,this::confirmShare);
        byRecipient=outlinedAction(R.string.share_by_recipient,this::chooseRecipient);
        int actionHeight=MaterialUi.dp(this,48);
        markedAction.setSingleLine(true);
        markedAction.setMinWidth(0);
        markedAction.setPaddingRelative(MaterialUi.dp(this,8),0,MaterialUi.dp(this,8),0);
        markedActions.addView(markedAction,new LinearLayout.LayoutParams(0,actionHeight,2));
        for (Button extra:new Button[]{share,byRecipient,clear}) {
            extra.setSingleLine(true);
            extra.setMinWidth(0);
            extra.setPaddingRelative(MaterialUi.dp(this,4),0,MaterialUi.dp(this,4),0);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,actionHeight,1);
            params.setMarginStart(MaterialUi.dp(this,8));
            markedActions.addView(extra,params);
        }
        markedBar.setVisibility(View.GONE);
        root.addView(markedBar);
        navigation=BeatDropNavigation.bar(this,activeTab,this::navigate);
        BeatDropNavigation.mount(root,navigation);
        showPage(page);
        root.setFocusableInTouchMode(true);
        setContentView(root);
        tabBack=new androidx.activity.OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() { returnToPrimaryTab(); }
        };
        getOnBackPressedDispatcher().addCallback(this,tabBack);
        navigate(activeTab);
        new Appearance(this).tint(root);
        root.requestFocus();
        updateStatus();
    }
    private String appearanceKey() {
        Appearance a=new Appearance(this);
        return a.key();
    }
    private static int destination(Intent intent) {
        if(intent==null||!BeatDropNavigation.DESTINATION.equals(intent.getAction()))return 0;
        return intent.getIntExtra(BeatDropNavigation.DESTINATION,0);
    }
    private void showPage(int id) {
        // No Event screen: Home hero owns start/stop/camera.
        page=BeatDropNavigation.HOME;
        ((View)libraryPage.getTag()).setVisibility(View.VISIBLE);
        ((View)eventPage.getTag()).setVisibility(View.GONE);
        pageTitle.setText(R.string.nav_home);
    }
    void returnToPrimaryTab() { navigation.setSelectedItemId(page); }

    // Pointify-style swipe navigation: horizontal swipe moves between
    // Home, Queue and Settings, same order as the bottom bar. A clear
    // horizontal fling only, so vertical scrolling and taps are untouched.
    private float swipeDownX, swipeDownY;
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (event.getAction() == android.view.MotionEvent.ACTION_DOWN) {
            swipeDownX = event.getX(); swipeDownY = event.getY();
        } else if (event.getAction() == android.view.MotionEvent.ACTION_UP) {
            float dx = event.getX() - swipeDownX;
            float dy = event.getY() - swipeDownY;
            int threshold = MaterialUi.dp(this, 96);
            if (Math.abs(dx) > threshold && Math.abs(dy) < Math.abs(dx) / 2) {
                int[] order = {BeatDropNavigation.HOME,
                        BeatDropNavigation.QUEUE, BeatDropNavigation.SETTINGS};
                int index = activeTab == BeatDropNavigation.HOME ? 0
                        : activeTab == BeatDropNavigation.QUEUE ? 1 : 2;
                int next = index + (dx < 0 ? 1 : -1);
                if (next >= 0 && next < order.length) {
                    navigation.setSelectedItemId(order[next]);
                    return true;
                }
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private boolean navigate(int id) {
        if (id==BeatDropNavigation.BACKLOG) { pendingBacklogMode=true; id=BeatDropNavigation.QUEUE; }
        boolean primary = id==BeatDropNavigation.HOME;
        if (!primary && !TabHost.isSecondary(id)) return false;
        var manager = getSupportFragmentManager();
        if (manager.isStateSaved()) return false;
        boolean moved = activeTab != id;
        if (moved) {
            if (cancelPendingLibraryShare()) updateStatus();
            var focused=getCurrentFocus();
            if (focused != null) {
                androidx.core.view.WindowInsetsControllerCompat controller =
                        androidx.core.view.ViewCompat.getWindowInsetsController(focused);
                if (controller != null) controller.hide(androidx.core.view.WindowInsetsCompat.Type.ime());
                focused.clearFocus();
            }
        }
        if (primary) showPage(id);
        primaryTabs.setVisibility(primary ? View.VISIBLE : View.GONE);
        secondaryTabs.setVisibility(primary ? View.GONE : View.VISIBLE);
        TabHost.show(manager,id,pendingBacklogMode); pendingBacklogMode=null;
        activeTab=id;
        refreshMarkedBar();
        tabBack.setEnabled(!primary);
        if (moved && id==BeatDropNavigation.HOME) {
            selection=marks.load();
            refreshLibrary();
        }
        return true;
    }
    private void readClipIntent(Intent intent) {
        if (intent==null || !EventMonitorService.OPEN_CLIP.equals(intent.getAction())) return;
        String id=intent.getStringExtra(EventMonitorService.CLIP_ID);
        if (id!=null && VideoAttachment.isLocalVideo(id)) {
            pendingClipId=id;
            pendingClipName=intent.getStringExtra(EventMonitorService.CLIP_NAME);
        }
    }

    private void buildHomePage(Bundle state) {
        LinearLayout hero=MaterialUi.hero(libraryPage);
        heroTitle=MaterialUi.title(this,R.string.home_hero_off_title);
        heroTitle.setSingleLine(false);
        heroTitle.setMaxLines(2);
        heroTitle.setEllipsize(null);
        MaterialUi.onHero(heroTitle);
        hero.addView(heroTitle);
        heroBody=MaterialUi.body(this,R.string.home_hero_off_body);
        MaterialUi.onHero(heroBody);
        hero.addView(heroBody,MaterialUi.spaced(this,6));
        LinearLayout heroActions=new LinearLayout(this);
        hero.addView(heroActions,MaterialUi.spaced(this,14));
        heroOne=actionButton(R.string.start_one_video,()->startEvent(EventMode.ONE));
        heroPersistent=outlinedAction(R.string.start_persistent,()->startEvent(EventMode.PERSISTENT));
        heroStop=actionButton(R.string.stop_event,this::stopEvent);
        heroCamera=outlinedAction(R.string.hero_camera,this::openCamera);
        MaterialUi.weighted(heroActions,heroOne); MaterialUi.weighted(heroActions,heroPersistent);
        MaterialUi.weighted(heroActions,heroStop); MaterialUi.weighted(heroActions,heroCamera);
        for (Button b:new Button[]{heroOne,heroPersistent,heroStop,heroCamera})
            b.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        // Weighted margins were for a two-button row; keep one even gap instead.
        for (int i=0;i<heroActions.getChildCount();i++) {
            LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)heroActions.getChildAt(i).getLayoutParams();
            lp.topMargin=0; if (i>0) lp.setMarginStart(MaterialUi.dp(this,8));
        }

        // One-time notice, only while notifications are actually
        // missing and until dismissed once (persisted). Existing
        // wording only; tapping opens permission/settings.
        com.google.android.material.card.MaterialCardView notice = MaterialUi.card(this);
        notice.setId(R.id.home_notification_notice);
        LinearLayout noticeBody = MaterialUi.column(this);
        int noticePad = MaterialUi.dp(this, 12);
        noticeBody.setPaddingRelative(noticePad, noticePad, noticePad, noticePad);
        notice.addView(noticeBody);
        TextView noticeText = MaterialUi.body(this,
                R.string.settings_notification_access_missing);
        noticeBody.addView(noticeText);
        LinearLayout noticeActions = new LinearLayout(this);
        noticeBody.addView(noticeActions, MaterialUi.spaced(this, 8));
        Button noticeAllow = outlinedAction(R.string.allow_event_notifications,
                this::requestNotifications);
        MaterialUi.weighted(noticeActions, noticeAllow);
        Button noticeDismiss = outlinedAction(R.string.dismiss_video, () -> {
            new SetupState(this).dismissNotificationNotice();
            updateStatus();
        });
        MaterialUi.weighted(noticeActions, noticeDismiss);
        notice.setOnClickListener(v -> requestNotifications());
        notice.setVisibility(View.GONE);
        homeNotificationNotice = notice;
        libraryPage.addView(notice, MaterialUi.spaced(this, 12));

        LinearLayout needsHead=new LinearLayout(this);
        needsHead.setGravity(android.view.Gravity.CENTER_VERTICAL);
        libraryPage.addView(needsHead,MaterialUi.spaced(this,4));
        needsHead.addView(MaterialUi.sectionTitle(this,R.string.home_needs_recipients),
                new LinearLayout.LayoutParams(0,-2,1));
        needsRows=MaterialUi.column(this);
        libraryPage.addView(needsRows,MaterialUi.spaced(this,8));

        LinearLayout recentHead=new LinearLayout(this);
        recentHead.setGravity(android.view.Gravity.CENTER_VERTICAL);
        libraryPage.addView(recentHead,MaterialUi.spaced(this,8));
        recentHead.addView(MaterialUi.sectionTitle(this,R.string.home_recent),
                new LinearLayout.LayoutParams(0,-2,1));
        refresh=outlinedAction(R.string.refresh_library,this::requestOrRefresh);
        if (refresh instanceof com.google.android.material.button.MaterialButton refreshButton) {
            refreshButton.setIconResource(R.drawable.ic_refresh);
            refreshButton.setIconPadding(MaterialUi.dp(this,6));
        }
        recentHead.addView(refresh);
        TextView hint=MaterialUi.body(this,R.string.home_recent_hint);
        libraryPage.addView(hint,MaterialUi.spaced(this,4));
        status=new TextView(this); MaterialUi.caption(status);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        libraryPage.addView(status,MaterialUi.spaced(this,4));
        LinearLayout filters=new LinearLayout(this);
        libraryPage.addView(filters);
        markedOnly=new com.google.android.material.checkbox.MaterialCheckBox(this);
        MaterialUi.body(markedOnly);
        markedOnly.setText(R.string.library_marked_only);
        markedOnly.setChecked(state!=null && state.getBoolean(MARKED_ONLY_STATE));
        filters.addView(markedOnly,new LinearLayout.LayoutParams(0,-2,1));
        eventOnlyCheck=new com.google.android.material.checkbox.MaterialCheckBox(this);
        MaterialUi.body(eventOnlyCheck);
        eventOnlyCheck.setText(R.string.show_event);
        eventOnlyCheck.setChecked(eventOnly);
        filters.addView(eventOnlyCheck,new LinearLayout.LayoutParams(0,-2,1));
        markedOnly.setOnCheckedChangeListener((b,checked)->{ renderRows(); updateStatus(); });
        eventOnlyCheck.setOnCheckedChangeListener((b,checked)->{
            if (eventOnly!=checked) { eventOnly=checked; applyEventFilter(); }
        });
        showAllVideos=new com.google.android.material.button.MaterialButton(this,null,com.google.android.material.R.attr.materialButtonOutlinedStyle);
        showAllVideos.setText(R.string.show_all); showAllVideos.setAllCaps(false);
        showAllVideos.setVisibility(View.GONE);
        showAllVideos.setOnClickListener(v->markedOnly.setChecked(false));
        libraryPage.addView(showAllVideos);
        recentRows=MaterialUi.column(this);
        libraryPage.addView(recentRows,MaterialUi.spaced(this,8));
        homeEmpty=MaterialUi.emptyState(libraryPage,R.string.home_empty_title,R.string.home_empty_body);
    }

    private void buildEventPage() {
        // Event is for using the service: actions and state only.
        // Explanations live in one-time setup below, never repeated.
        LinearLayout session=MaterialUi.section(eventPage,R.string.event_session_section);
        eventSummary=new TextView(this); MaterialUi.secondary(eventSummary);
        session.addView(eventSummary);
        eventTier=new LinearLayout(this);
        session.addView(eventTier,MaterialUi.spaced(this,8));
        eventVideoAccess=outlinedAction(R.string.choose_library_access,this::requestOrRefresh);
        session.addView(eventVideoAccess,MaterialUi.spaced(this,8));
        LinearLayout row=new LinearLayout(this); session.addView(row,MaterialUi.spaced(this,12));
        eventOne=actionButton(R.string.start_one_video_full,()->startEvent(EventMode.ONE));
        eventPersistent=outlinedAction(R.string.start_persistent_full,()->startEvent(EventMode.PERSISTENT));
        MaterialUi.weighted(row,eventOne); MaterialUi.weighted(row,eventPersistent);
        eventStop=actionButton(R.string.stop_event,this::stopEvent);
        session.addView(eventStop,MaterialUi.spaced(this,8));
        session.addView(outlinedAction(R.string.open_camera,this::openCamera),MaterialUi.spaced(this,8));
        eventNotificationButton=outlinedAction(R.string.allow_event_notifications,this::requestNotifications);
        session.addView(eventNotificationButton,MaterialUi.spaced(this,8));
        // Setup/status live in Settings, always visible there.
    }

    private Button outlinedAction(int label,Runnable action) {
        MaterialButton b=new MaterialButton(this,null,com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setText(label); b.setAllCaps(false); b.setOnClickListener(v->action.run());return b;
    }
    private Button actionButton(int label,Runnable action) {
        Button b=new MaterialButton(this); b.setText(label); b.setAllCaps(false);
        b.setOnClickListener(v -> action.run()); return b;
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(MARKED_ONLY_STATE, markedOnly.isChecked());
        state.putInt("mainPage",page);
        state.putInt("activeTab",activeTab);
        state.putInt("pendingDestination",pendingDestination);
        state.putBoolean("pendingEventReview",pendingEventReview);
        state.putBoolean("eventOnly",eventOnly);
        state.putString("pendingClipId",pendingClipId);
        state.putString("pendingClipName",pendingClipName);
        if (pendingBacklogMode!=null) state.putBoolean("pendingBacklogMode",pendingBacklogMode);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 22) recreate();
        if (request == XposedProviderActions.PHOTOS_REQUEST) {
            String video = photosOperationVideo, name = photosOperationName;
            photosOperationVideo = null; photosOperationName = null;
            if (video != null && result == RESULT_OK && data != null) {
                try {
                    String link = PhotosLink.validate(data.getStringExtra(XposedProviderActions.LINK));
                    MaterialUi.dialog(this).setTitle(name)
                            .setMessage(getString(R.string.handoff_confirm,link))
                            .setNegativeButton(android.R.string.cancel,null)
                            .setPositiveButton(R.string.handoff_save,(d,w) -> {
                                photosLinks.save(video,link); renderRows(); updateStatus();
                            }).show();
                } catch (IllegalArgumentException failure) { status.setText(R.string.photos_link_invalid); }
            } else if (video != null) android.widget.Toast.makeText(this,R.string.xposed_action_unavailable,android.widget.Toast.LENGTH_LONG).show();
        }
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (EventMonitorService.REVIEW.equals(intent.getAction())) {
            pendingEventReview = true;
            return;
        }
        if (EventMonitorService.OPEN_CLIP.equals(intent.getAction())) {
            readClipIntent(intent);
            return;
        }
        int target=destination(intent);
        if(target!=0){pendingDestination=target;return;}
        if (EventTileService.OPEN_EVENT.equals(intent.getAction()))
            pendingDestination = BeatDropNavigation.HOME;
    }
    @Override protected void onResume() {
        super.onResume();
        PreviewUpdates.maybeAutoUpdate(this);
        // QR reserved before its link existed: publish on any resume, not only Queue.
        new Thread(() -> { PhotosLinkStore links = new PhotosLinkStore(this); for (DeliveryRequest.Item item : new DeliveryStore(this).read()) { String link = item.link() != null && !item.link().isBlank() ? item.link() : links.get(item.video()); ManagedQrSync.publishReservedLinksForVideo(this, item.video(), link); } }, "qr-link-publish").start();
        if(!appearanceKey().equals(appliedAppearance)){recreate();return;}
        if (pendingEventReview) {
            pendingEventReview = false;
            if (events.active()) {
                eventOnly = true;
                pendingDestination = BeatDropNavigation.HOME;
                applyEventFilter();
            }
        }
        if(pendingDestination!=0){int target=pendingDestination;pendingDestination=0;
            navigation.setSelectedItemId(target);
        }
        selection = marks.load();
        if (!events.active()) eventOnly = false;
        if (!busy) refreshLibrary();
        if (pendingClipId!=null) {
            String id=pendingClipId, name=pendingClipName;
            pendingClipId=null; pendingClipName=null;
            navigation.setSelectedItemId(BeatDropNavigation.HOME);
            LocalMedia.Clip clip=allClips.stream().filter(c->c.id().equals(id)).findFirst()
                    .orElseGet(()->new LocalMedia.Clip(id,name,0,0));
            chooseDeliveryChannel(clip);
        }
    }
    @Override protected void onPause() {
        if (cancelPendingLibraryShare()) updateStatus();
        super.onPause();
    }
    private boolean hasAccess() {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
                || (Build.VERSION.SDK_INT >= 34 && checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                == PackageManager.PERMISSION_GRANTED);
    }
    private void requestOrRefresh() {
        if (hasAccess() && !(Build.VERSION.SDK_INT >= 34
                && checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED)) {
            refreshLibrary(); return;
        }
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        requestPermissions(Build.VERSION.SDK_INT >= 34
                ? new String[]{permission, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED}
                : new String[]{permission}, VIDEO_PERMISSION);
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code == VIDEO_PERMISSION) refreshLibrary();
        if (code == EVENT_NOTIFICATION_PERMISSION) {
            updateStatus();
            if (events.active() && hasFullAccess() && hasEventNotificationAccess()) startMonitor();
        }
    }
    private void refreshLibrary() { refreshLibrary(List.of()); }
    private void refreshLibrary(List<String> confirmedUnavailable) {
        refreshLibrary(confirmedUnavailable, () -> false);
    }
    private void refreshLibrary(List<String> confirmedUnavailable, java.util.function.BooleanSupplier unreadableReviewCurrent) {
        cancelPendingLibraryShare();
        int request = ++generation;
        loadedFullLibrary = false;
        boolean fullAccessAtStart = hasFullAccess();
        if (!hasAccess()) {
            allClips = List.of(); clips = List.of(); busy = false; renderRows(); updateStatus(); return;
        }
        busy = true; updateStatus();
        worker.execute(() -> {
            try {
                List<LocalMedia.Clip> loaded = LocalMedia.read(getContentResolver());
                runOnUiThread(() -> {
                    if (isDestroyed() || request != generation) return;
                    allClips = loaded;
                    loadedFullLibrary = fullAccessAtStart && hasFullAccess();
                    if (loadedFullLibrary && !confirmedUnavailable.isEmpty()) {
                        Set<String> stillAvailable = available();
                        for (String id : confirmedUnavailable) {
                            if (!stillAvailable.contains(id)) selection.setMarked(id, false);
                        }
                        marks.save(selection);
                    }
                    busy = false; applyEventFilter();
                    if (unreadableReviewCurrent.getAsBoolean()) {
                        status.setText(R.string.video_unavailable);
                    }
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || request != generation) return;
                    allClips = List.of(); clips = List.of(); busy = false; renderRows(); updateStatus();
                    status.setText(R.string.library_failed);
                });
            }
        });
    }
    private boolean hasFullAccess() {
        return EventPermissions.hasFullVideoAccess(this);
    }
    /** In-app start mirrors the camera gestures: one video, or a persistent event. */
    private void startEvent(EventMode mode) {
        if (events.active()) {
            if (mode==EventMode.PERSISTENT && events.mode()==EventMode.ONE) {
                events.setMode(EventMode.PERSISTENT);
                EventControl.refreshSurfaces(this); startMonitor(); applyEventFilter();
            }
            return;
        }
        if (!hasFullAccess()) { updateStatus(); return; }
        busy = true; updateStatus();
        worker.execute(() -> {
            try {
                List<LocalMedia.Clip> baseline = LocalMedia.read(getContentResolver());
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (!hasFullAccess()) { busy=false; updateStatus(); status.setText(R.string.event_full_permission); return; }
                    List<String> ids = new ArrayList<>();
                    // Baseline is every existing video, unknown
                    // duration included: excluding those made old
                    // Jan/Jul clips look new to the event filter.
                    long now = System.currentTimeMillis();
                    for (LocalMedia.Clip clip : baseline)
                        if (clip.durationMillis() > 0
                                || clip.recordedMillis() < now - 3L*60*60*1000)
                            ids.add(clip.id());
                    events.start(ids, mode); EventControl.refreshSurfaces(this);
                    eventOnly = true; allClips = baseline; busy = false;
                    applyEventFilter(); startMonitor();
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false; updateStatus(); status.setText(R.string.library_failed);
                });
            }
        });
    }
    private void stopEvent() {
        events.stop(); EventControl.refreshSurfaces(this);
        stopService(new Intent(this, EventMonitorService.class));
        eventOnly = false; applyEventFilter();
    }
    private boolean hasEventNotificationAccess() {
        // Actual availability, not just the runtime permission: a
        // granted permission with notifications switched off in
        // system settings still cannot notify.
        return EventPermissions.hasNotificationsAvailable(this);
    }
    private void requestNotifications() {
        if (!EventPermissions.hasNotificationPermission(this)) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    EVENT_NOTIFICATION_PERMISSION);
        } else if (!hasEventNotificationAccess()) {
            // Permission granted but notifications off: only system
            // settings can turn them back on.
            try {
                startActivity(new Intent(
                        android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,
                                getPackageName()));
            } catch (ActivityNotFoundException ignored) { }
        } else if (events.active() && hasFullAccess()) startMonitor();
    }
    private void startMonitor() {
        try {
            startForegroundService(new Intent(this, EventMonitorService.class));
        } catch (RuntimeException e) {
            eventSummary.setText(R.string.event_monitor_unavailable);
        }
    }
    private void applyEventFilter() {
        if (eventOnlyCheck!=null && eventOnlyCheck.isChecked()!=eventOnly)
            eventOnlyCheck.setChecked(eventOnly);
        if (eventOnly && events.active()) {
            if (!hasFullAccess()) {
                clips = List.of(); renderRows(); updateStatus();
                status.setText(R.string.event_full_permission); return;
            }
            List<String> ids = new ArrayList<>();
            for (LocalMedia.Clip clip : allClips) ids.add(clip.id());
            Set<String> added = new HashSet<>(EventSession.newVideos(events.baseline(), ids));
            List<LocalMedia.Clip> filtered = new ArrayList<>();
            long startedAt = events.startedAt();
            for (LocalMedia.Clip clip : allClips) {
                if (!added.contains(clip.id())) continue;
                if (clip.durationMillis() <= 0) continue;
                // Filmed during the event: allow a recording already
                // running when tapped, never months-old clips that
                // merely re-entered MediaStore visibility.
                if (startedAt > 0 && clip.recordedMillis() < startedAt - 3L*60*60*1000) continue;
                filtered.add(clip);
            }
            filtered.sort((a,b) -> Long.compare(b.recordedMillis(), a.recordedMillis()));
            clips = filtered;
        } else clips = allClips;
        renderRows(); updateStatus();
    }

    private void openCamera() {
        try { startActivity(new Intent(android.provider.MediaStore.INTENT_ACTION_VIDEO_CAMERA)); }
        catch (ActivityNotFoundException | SecurityException e) { status.setText(R.string.camera_unavailable); }
    }
    /**
     * One visible line naming what is actually active, detected now;
     * explanation lives behind Show details. No "tier" wording.
     */
    /** One active mode chip (+ Root badge), never a capability grocery list. */
    private void renderModeChip() {
        if (eventTier==null) return;
        eventTier.removeAllViews();
        boolean xposed=!BuildConfig.STORE
                && TierDetector.tier(this)==CapabilityTier.Tier.XPOSED;
        TextView chip=MaterialUi.chip(this,
                getString(xposed?R.string.setup_xposed:R.string.setup_regular),true);
        eventTier.addView(chip);
        if (!BuildConfig.STORE
                && TierDetector.rootState(this)==CapabilityTier.RootState.GRANTED) {
            TextView badge=MaterialUi.chip(this,getString(R.string.active_root_badge),true);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,-2);
            params.setMarginStart(MaterialUi.dp(this,8));
            eventTier.addView(badge,params);
        }
        new Appearance(this).tintOnCard(eventTier);
    }
    private String linkSourceText() {
        return getString(TierDetector.linkSource(this) == CapabilityTier.LinkSource.PHOTOS
                ? R.string.tier_link_photos : R.string.tier_link_drive);
    }
    private Map<String, List<DeliveryRequest.Item>> deliveriesByVideo() {
        Map<String, List<DeliveryRequest.Item>> byVideo = new HashMap<>();
        try {
            for (DeliveryRequest.Item item : new DeliveryStore(this).read())
                byVideo.computeIfAbsent(item.video(), k -> new ArrayList<>()).add(item);
        } catch (IllegalStateException unreadable) { /* Rows still render without queue state. */ }
        return byVideo;
    }

    /** One-line delivery state for a clip, from queue + assigned names + saved link. */
    private String clipState(LocalMedia.Clip clip, List<DeliveryRequest.Item> items) {
        boolean pending=false, ready=false, awaiting=false, sent=false, active=false, failed=false;
        for (DeliveryRequest.Item item : items) {
            switch (item.state()) {
                case PENDING_LINK -> { pending=true; active=true; }
                case READY -> { ready=true; active=true; }
                case AWAITING_APPROVAL, REVIEW_REQUIRED -> { awaiting=true; active=true; }
                case SENT -> sent=true;
                case FAILED -> failed=true;
                case CANCELLED -> { }
            }
        }
        // Link status, named by source: Drive has/uploading/done/error,
        // Xposed Google Photos waiting/done/error. Never a vague pending.
        boolean photos = TierDetector.linkSource(this)
                == CapabilityTier.LinkSource.PHOTOS;
        if (failed && !active) return getString(photos
                ? R.string.link_photos_error : R.string.link_drive_error);
        if (pending) return getString(photos
                ? R.string.link_photos_uploading : R.string.link_drive_uploading);
        if (ready || awaiting) return getString(photos
                ? R.string.link_photos_done : R.string.link_drive_done);
        if (awaiting) return getString(R.string.clip_awaiting);
        if (ready) return getString(R.string.clip_link_ready);
        if (sent && !active) return getString(R.string.clip_sent);
        List<String> assigned = recipients.get(clip.id());
        if (!assigned.isEmpty()) return getString(R.string.assigned_to, String.join(", ", assigned));
        if (!photosLinks.get(clip.id()).isEmpty()) return getString(R.string.clip_link_ready);
        // Only videos filmed while a BeatDrop mode was active wait for
        // recipients; ordinary recent videos carry no label.
        EventStore events = new EventStore(this);
        if (events.captured().contains(clip.id()) && !events.dismissed().contains(clip.id()))
            return getString(R.string.clip_needs_recipients);
        return null;
    }

    private boolean needsRecipients(LocalMedia.Clip clip, Map<String, List<DeliveryRequest.Item>> byVideo) {
        if (clip.durationMillis() <= 0) return false;
        EventStore events = new EventStore(this);
        if (!events.captured().contains(clip.id())
                || events.dismissed().contains(clip.id())) return false;
        List<DeliveryRequest.Item> items = byVideo.getOrDefault(clip.id(), List.of());
        boolean queued = items.stream().anyMatch(item ->
                item.state() != DeliveryRequest.State.CANCELLED
                        && item.state() != DeliveryRequest.State.FAILED);
        return !queued && recipients.get(clip.id()).isEmpty();
    }

    private void renderRows() {
        if (needsRows == null) return;
        // Rows are rebuilt below; drop the previous cards' checkboxes
        // so markBoxes only ever holds copies currently on Home.
        markBoxes.clear();
        thumbnailGeneration++;
        Map<String, List<DeliveryRequest.Item>> byVideo = deliveriesByVideo();
        if (markedOnly.isChecked()) {
            List<LocalMedia.Clip> marked = new ArrayList<>();
            for (LocalMedia.Clip clip : clips) if (selection.contains(clip.id())) marked.add(clip);
            shownClips = marked;
        } else shownClips = clips;
        needsRows.removeAllViews();
        int needs = 0;
        for (LocalMedia.Clip clip : clips) {
            if (needs >= 5) break;
            if (!needsRecipients(clip, byVideo)) continue;
            needsRows.addView(clipRow(clip, byVideo, true));
            needs++;
        }
        if (needs == 0) {
            TextView none = MaterialUi.body(this, hasAccess() && !clips.isEmpty()
                    ? R.string.home_needs_empty : R.string.home_needs_none);
            needsRows.addView(none);
        }
        recentRows.removeAllViews();
        int shown = Math.min(shownClips.size(), 60);
        for (int i = 0; i < shown; i++) recentRows.addView(clipRow(shownClips.get(i), byVideo, false));
        homeEmpty.setVisibility(shownClips.isEmpty() && !busy ? View.VISIBLE : View.GONE);
        // Rows are rebuilt after the one-time root tint; re-apply the
        // chosen colors so new cards/buttons match the background.
        Appearance appearance = new Appearance(this);
        appearance.tint(needsRows);
        appearance.tint(recentRows);
    }

    private View clipRow(LocalMedia.Clip clip, Map<String, List<DeliveryRequest.Item>> byVideo, boolean dismissible) {
        com.google.android.material.card.MaterialCardView card = MaterialUi.card(this);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.bottomMargin = MaterialUi.dp(this, 12);
        card.setLayoutParams(cardParams);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        // Breathing room: text never touches the card edge, the
        // thumbnail, or the action circles (Eitan, 26 Dec).
        row.setPaddingRelative(MaterialUi.dp(this, 16), MaterialUi.dp(this, 14),
                MaterialUi.dp(this, 12), MaterialUi.dp(this, 14));
        boolean showDirectDrive = BuildConfig.DRIVE_DELIVERY && VideoAttachment.isLocalVideo(clip.id());
        LinearLayout cardContent = showDirectDrive ? MaterialUi.column(this) : null;
        if (cardContent == null) card.addView(row);
        else {
            card.addView(cardContent);
            cardContent.addView(row);
        }
        ImageView thumb = new ImageView(this);
        int size = MaterialUi.dp(this, 72);
        LinearLayout.LayoutParams thumbParams = new LinearLayout.LayoutParams(size, size);
        thumbParams.setMarginEnd(MaterialUi.dp(this, 16));
        thumb.setLayoutParams(thumbParams);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setImageResource(R.drawable.ic_nav_videos);
        thumb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.graphics.drawable.GradientDrawable backdrop =
                new android.graphics.drawable.GradientDrawable();
        backdrop.setCornerRadius(MaterialUi.dp(this, 18));
        backdrop.setColor(com.google.android.material.color.MaterialColors.getColor(thumb,
                com.google.android.material.R.attr.colorSurfaceContainerHighest));
        thumb.setBackground(backdrop);
        thumb.setClipToOutline(true);
        android.widget.FrameLayout thumbStage=new android.widget.FrameLayout(this);
        thumbStage.setLayoutParams(thumbParams);
        thumb.setLayoutParams(new android.widget.FrameLayout.LayoutParams(-1,-1));
        thumbStage.addView(thumb);
        MaterialButton playMarker=new MaterialButton(this,null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        playMarker.setIconResource(R.drawable.ic_play);
        playMarker.setIconSize(MaterialUi.dp(this,20));
        playMarker.setIconPadding(0);
        // Icon-only button: without this the glyph hugs the start
        // edge instead of sitting dead center on the thumbnail.
        playMarker.setIconGravity(
                com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START);
        playMarker.setGravity(android.view.Gravity.CENTER);
        playMarker.setCornerRadius(MaterialUi.dp(this,999));
        playMarker.setPadding(0,0,0,0);
        playMarker.setMinWidth(0); playMarker.setMinimumWidth(0);
        playMarker.setInsetTop(0); playMarker.setInsetBottom(0);
        playMarker.setContentDescription(getString(R.string.play_video)+": "+clip.name());
        int markerSize=MaterialUi.dp(this,36);
        thumbStage.addView(playMarker,new android.widget.FrameLayout.LayoutParams(
                markerSize,markerSize,android.view.Gravity.CENTER));
        playMarker.setOnClickListener(v->playOptions(clip));
        row.addView(thumbStage);
        loadThumbnail(clip.id(), thumb);
        LinearLayout texts = MaterialUi.column(this);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        String name = clip.name() == null || clip.name().trim().isEmpty()
                ? getString(R.string.unnamed_video) : clip.name();
        TextView title = new TextView(this);
        title.setText(name);
        MaterialUi.rowTitle(title);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(title);
        DateTimeFormatter format = DateTimeFormatter.ofLocalizedDateTime(
                        FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(getResources().getConfiguration().getLocales().get(0))
                .withZone(ZoneId.systemDefault());
        String date = clip.recordedMillis() > 0
                ? format.format(Instant.ofEpochMilli(clip.recordedMillis()))
                : getString(R.string.unknown_date);
        String duration = clip.durationMillis() > 0
                ? elapsedVideoTime(clip.durationMillis())
                : getString(R.string.library_duration_unknown);
        TextView meta = MaterialUi.body(this, 0);
        meta.setText(date + " · " + duration);
        texts.addView(meta, MaterialUi.spaced(this, 4));
        String state = clipState(clip, byVideo.getOrDefault(clip.id(), List.of()));
        if (state != null) {
            boolean ready = state.equals(getString(R.string.clip_link_ready))
                    || state.equals(getString(R.string.clip_sent));
            LinearLayout chipRow = new LinearLayout(this);
            TextView chip = MaterialUi.chip(this, state, ready);
            // Tapping Link pending (or any link state) opens what's
            // already linked for this video, by category.
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(v -> showLinked(clip,
                    byVideo.getOrDefault(clip.id(), List.of())));
            chipRow.addView(chip);
            texts.addView(chipRow, MaterialUi.spaced(this, 8));
        }
        // Assigned recipients belong to this video, never a global
        // side button: a count chip on the card opens exactly this
        // video's list, with remove/edit per recipient.
        List<DeliveryRequest.Item> assignedItems = byVideo.getOrDefault(clip.id(), List.of())
                .stream().filter(item -> item.state() != DeliveryRequest.State.CANCELLED)
                .toList();
        if (!assignedItems.isEmpty()) {
            LinearLayout assignedRow = new LinearLayout(this);
            TextView assignedChip = MaterialUi.chip(this,
                    getString(R.string.assigned_recipients_count, assignedItems.size()), false);
            assignedChip.setClickable(true);
            assignedChip.setFocusable(true);
            assignedChip.setContentDescription(
                    getString(R.string.assigned_recipients) + ": " + name);
            assignedChip.setOnClickListener(v -> showAssignedRecipients(clip));
            assignedRow.addView(assignedChip);
            texts.addView(assignedRow, MaterialUi.spaced(this, 8));
        }
        if (dismissible) {
            Button dismiss = new com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
            dismiss.setText(R.string.dismiss_video);
            dismiss.setAllCaps(false);
            dismiss.setContentDescription(getString(R.string.dismiss_video) + ": " + name);
            dismiss.setOnClickListener(v -> {
                new EventStore(this).dismiss(clip.id());
                renderRows();
            });
            texts.addView(dismiss);
        }
        // Per-video quick share (DESIGN: icon circle = utility):
        // recipient choice for exactly this video, same flow as the
        // card tap, without touching the mark. Only available videos
        // get a card at all, so unavailable ones never show it.
        com.google.android.material.button.MaterialButton quickShare =
                new com.google.android.material.button.MaterialButton(this, null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle);
        quickShare.setId(R.id.quick_share_button);
        quickShare.setIconResource(R.drawable.ic_send_beatdrop);
        quickShare.setIconSize(MaterialUi.dp(this, 26));
        quickShare.setIconGravity(
                com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START);
        quickShare.setIconPadding(0);
        quickShare.setCornerRadius(MaterialUi.dp(this, 999));
        quickShare.setPadding(0, 0, 0, 0);
        quickShare.setMinWidth(0);
        quickShare.setMinimumWidth(0);
        quickShare.setInsetTop(0);
        quickShare.setInsetBottom(0);
        quickShare.setContentDescription(getString(R.string.quick_share) + ": " + name);
        quickShare.setOnClickListener(v -> chooseDeliveryChannel(clip));
        int quickSize = MaterialUi.dp(this, 48);
        LinearLayout.LayoutParams quickParams =
                new LinearLayout.LayoutParams(quickSize, quickSize);
        quickParams.setMarginStart(MaterialUi.dp(this, 8));
        quickParams.setMarginEnd(MaterialUi.dp(this, 2));
        row.addView(quickShare, quickParams);
        com.google.android.material.checkbox.MaterialCheckBox mark =
                new com.google.android.material.checkbox.MaterialCheckBox(this);
        MaterialUi.body(mark);
        mark.setChecked(selection.contains(clip.id()));
        mark.setContentDescription(getString(R.string.mark_video) + ": " + name);
        markBoxes.computeIfAbsent(clip.id(), id -> new ArrayList<>()).add(mark);
        mark.setOnCheckedChangeListener((b, checked) -> {
            if (syncingMarks) return;
            selection.setMarked(clip.id(), checked);
            marks.save(selection);
            // Sync this clip's other card copy (Needs vs Recent) in
            // place, keeping scroll, thumbnails and accessibility
            // focus; the guard stops the synced copies' listeners
            // from re-saving the same selection.
            syncingMarks = true;
            try {
                for (var copy : markBoxes.getOrDefault(clip.id(), List.of()))
                    copy.setChecked(checked);
            } finally {
                syncingMarks = false;
            }
            if (markedOnly.isChecked()) renderRows();
            updateStatus();
        });
        row.addView(mark);
        // One direct, private upload entry for the selected local clip. Recipients are optional later.
        if (cardContent != null) {
            Button drive = actionButton(R.string.video_upload_drive, () -> openDirectDrive(clip, name));
            drive.setId(R.id.direct_drive_button);
            drive.setContentDescription(getString(R.string.video_upload_drive) + ": " + name);
            drive.setMinHeight(MaterialUi.dp(this, 48));
            LinearLayout.LayoutParams driveParams = new LinearLayout.LayoutParams(-1, -2);
            driveParams.setMarginStart(MaterialUi.dp(this, 16));
            driveParams.setMarginEnd(MaterialUi.dp(this, 16));
            driveParams.bottomMargin = MaterialUi.dp(this, 12);
            cardContent.addView(drive, driveParams);
        }
        card.setContentDescription(name + ". " + state);
        card.setOnClickListener(v -> chooseDeliveryChannel(clip));
        card.setOnLongClickListener(v -> { review(clip); return true; });
        return card;
    }

    private void openDirectDrive(LocalMedia.Clip clip, String name) {
        Intent intent = directDriveIntent(this, BuildConfig.DRIVE_DELIVERY, busy, hasAccess(),
                available().contains(clip.id()), clip.id(), name);
        if (intent == null) {
            status.setText(busy ? R.string.library_loading : R.string.video_unavailable);
            return;
        }
        try { if (!DrivePopup.show(this, intent, bundle -> {})) throw new ActivityNotFoundException(); }
        catch (ActivityNotFoundException e) { status.setText(R.string.video_drive_open_failed); }
        catch (SecurityException e) { status.setText(R.string.video_unavailable); }
    }

    static Intent directDriveIntent(android.content.Context context, boolean enabled, boolean busy,
            boolean hasAccess, boolean present, String video, String label) {
        if (!enabled || busy || !hasAccess || !present || !VideoAttachment.isLocalVideo(video)) return null;
        return new Intent().setClassName(context, "com.alroy.beatdrop.DriveDeliveryActivity")
                .putExtra("video", video).putExtra("label", label);
    }

    private void loadThumbnail(String id, ImageView target) {
        android.graphics.Bitmap cached = thumbnailCache.get(id);
        if (cached != null) { target.setImageBitmap(cached); return; }
        if (Build.VERSION.SDK_INT < 29) return;
        int generation = thumbnailGeneration;
        thumbnails.execute(() -> {
            android.graphics.Bitmap bitmap;
            try {
                bitmap = getContentResolver().loadThumbnail(Uri.parse(id),
                        new android.util.Size(192, 192), null);
            } catch (java.io.IOException | RuntimeException unavailable) {
                return; // Placeholder icon stays; the row still works.
            }
            if (bitmap == null) return;
            runOnUiThread(() -> {
                if (isDestroyed() || generation != thumbnailGeneration) return;
                if (thumbnailCache.size() > 80) thumbnailCache.clear();
                thumbnailCache.put(id, bitmap);
                target.setImageBitmap(bitmap);
            });
        });
    }

    private Set<String> available() {
        Set<String> ids = new HashSet<>();
        for (LocalMedia.Clip clip : allClips) ids.add(clip.id());
        return ids;
    }
    private void updateStatus() {
        EventMode mode = events.mode();
        heroTitle.setText(switch (mode) {
            case OFF -> R.string.home_hero_off_title;
            case ONE -> R.string.home_hero_one_title;
            case PERSISTENT -> R.string.home_hero_event_title;
        });
        heroBody.setText(switch (mode) {
            case OFF -> R.string.home_hero_off_body;
            case ONE -> R.string.home_hero_one_body;
            case PERSISTENT -> R.string.home_hero_event_body;
        });
        heroOne.setVisibility(mode == EventMode.OFF ? View.VISIBLE : View.GONE);
        heroPersistent.setVisibility(mode == EventMode.PERSISTENT ? View.GONE : View.VISIBLE);
        heroStop.setVisibility(mode == EventMode.OFF ? View.GONE : View.VISIBLE);
        // Name matches context: one-video armed is cancelled, a
        // persistent event is stopped. Same action, correct label.
        heroStop.setText(mode == EventMode.ONE
                ? R.string.cancel_one_video : R.string.stop_event);
        eventStop.setText(mode == EventMode.ONE
                ? R.string.cancel_one_video : R.string.stop_event);
        heroOne.setEnabled(!busy); heroPersistent.setEnabled(!busy); heroStop.setEnabled(!busy);
        eventOne.setVisibility(mode == EventMode.OFF ? View.VISIBLE : View.GONE);
        eventPersistent.setVisibility(mode == EventMode.PERSISTENT ? View.GONE : View.VISIBLE);
        eventStop.setVisibility(mode == EventMode.OFF ? View.GONE : View.VISIBLE);
        eventOne.setEnabled(!busy); eventPersistent.setEnabled(!busy); eventStop.setEnabled(!busy);
        boolean notificationAccess = hasEventNotificationAccess();
        eventNotificationButton.setVisibility(notificationAccess ? View.GONE : View.VISIBLE);
        if (homeNotificationNotice != null)
            homeNotificationNotice.setVisibility(!notificationAccess
                    && !new SetupState(this).notificationNoticeDismissed()
                    ? View.VISIBLE : View.GONE);
        boolean fullVideoAccess = hasFullAccess();
        eventVideoAccess.setVisibility(fullVideoAccess ? View.GONE : View.VISIBLE);
        eventVideoAccess.setEnabled(!busy);
        eventSummary.setText(!fullVideoAccess ? R.string.event_full_permission
                : switch (mode) {
                    case OFF -> R.string.event_inactive_description;
                    case ONE -> R.string.home_hero_one_body;
                    case PERSISTENT -> R.string.event_active_description;
                });
        int unavailable = 0;
        Set<String> visible = available();
        for (String id : selection.snapshot()) if (!visible.contains(id)) unavailable++;
        int count = selection.snapshot().size() - unavailable;
        share.setEnabled(!busy && count > 0 && unavailable == 0 && hasAccess());
        renderModeChip();
        refreshMarkedBar();
        clear.setEnabled(!busy && selection.snapshot().size() > 0); refresh.setEnabled(!busy);
        // Granted: refresh icon only. Missing: plain Allow video access.
        // Never the combined confusing label.
        if (hasFullAccess()) {
            refresh.setText("");
            refresh.setContentDescription(getString(R.string.refresh_library));
            if (refresh instanceof com.google.android.material.button.MaterialButton rb) {
                rb.setIconResource(R.drawable.ic_refresh);
                rb.setIconGravity(com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START);
                rb.setIconPadding(0);
                rb.setCornerRadius(MaterialUi.dp(this,999));
                rb.setPadding(0,0,0,0);
                rb.setMinWidth(0); rb.setMinimumWidth(0);
                rb.setInsetTop(0); rb.setInsetBottom(0);
            }
            int size=MaterialUi.dp(this,40);
            refresh.setLayoutParams(new LinearLayout.LayoutParams(size,size));
        } else {
            refresh.setText(R.string.choose_library_access);
            refresh.setContentDescription(getString(R.string.choose_library_access));
            if (refresh instanceof com.google.android.material.button.MaterialButton rb) {
                rb.setIcon(null);
                rb.setCornerRadius(MaterialUi.dp(this,999));
            }
            refresh.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        }
        markedOnly.setEnabled(!busy && hasAccess());
        eventOnlyCheck.setVisibility(events.active() ? View.VISIBLE : View.GONE);
        showAllVideos.setVisibility(!busy && hasAccess() && markedOnly.isChecked()
                && shownClips.isEmpty() && !clips.isEmpty() ? View.VISIBLE : View.GONE);
        if (busy) status.setText(R.string.library_loading);
        else if (!hasAccess()) status.setText(R.string.library_permission);
        else if (!hasFullAccess() && unavailable > 0) status.setText(R.string.library_partial_selection_help);
        else if (markedOnly.isChecked() && shownClips.isEmpty() && unavailable == 0)
            status.setText(R.string.library_no_marked_matches);
        else if (clips.isEmpty() && count == 0 && unavailable == 0)
            status.setText(R.string.library_empty);
        else status.setText(librarySummary(shownClips.size(), count, unavailable));
    }

    private Map<String, List<String>> recipientGroups() {
        List<String> ids = selection.snapshot();
        return Recipients.groups(ids, recipients.forIds(ids));
    }
    /** Video actions: compact icon+word rows, never a plain text list. */
    private void review(LocalMedia.Clip clip) {
        LinearLayout content = MaterialUi.column(this);
        int inset = MaterialUi.dp(this, 24);
        content.setPaddingRelative(inset, MaterialUi.dp(this, 8), inset, 0);
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(this)
                .setTitle(clip.name() == null ? getString(R.string.unnamed_video) : clip.name())
                .setView(content)
                .setNegativeButton(R.string.close, null).create();
        int assigned = deliveriesByVideo().getOrDefault(clip.id(), List.of()).stream()
                .filter(item -> item.state() != DeliveryRequest.State.CANCELLED)
                .toList().size();
        Object[][] actions = {
                {R.drawable.ic_play, getString(R.string.play_video),
                        (Runnable) () -> playOptions(clip)},
                {R.drawable.ic_send_beatdrop, getString(R.string.delivery_add_recipient),
                        (Runnable) () -> chooseDeliveryChannel(clip)},
                {R.drawable.ic_people,
                        getString(R.string.assigned_recipients_count, assigned),
                        (Runnable) () -> showAssignedRecipients(clip)},
                {R.drawable.ic_share, getString(R.string.photos_link_action),
                        (Runnable) () -> photosMenu(clip)},
                {R.drawable.ic_channel_qr, getString(R.string.qr_title),
                        (Runnable) () -> qrMenu(clip)},
        };
        for (Object[] action : actions) {
            MaterialButton row = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            row.setText((String) action[1]);
            row.setIconResource((Integer) action[0]);
            row.setIconSize(MaterialUi.dp(this, 24));
            row.setIconPadding(MaterialUi.dp(this, 12));
            row.setIconGravity(com.google.android.material.button.MaterialButton
                    .ICON_GRAVITY_TEXT_START);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL
                    | android.view.Gravity.START);
            row.setAllCaps(false);
            row.setCornerRadius(MaterialUi.dp(this, 16));
            Runnable run = (Runnable) action[2];
            row.setOnClickListener(v -> { dialog.dismiss(); run.run(); });
            content.addView(row, new LinearLayout.LayoutParams(
                    -1, MaterialUi.dp(this, 52)));
            LinearLayout.LayoutParams params =
                    (LinearLayout.LayoutParams) row.getLayoutParams();
            params.bottomMargin = MaterialUi.dp(this, 8);
        }
        dialog.show();
    }
    private void qrMenu(LocalMedia.Clip clip) {
        // Local QR identity preview deleted: only Firebase QR
        // (Queue) and a direct Photos link are real recipient QRs.
        String saved = photosLinks.get(clip.id());
        if (saved.isEmpty()) { captureDelivery(java.util.Collections.singletonList(clip), DeliveryChannel.QR); return; }
        try {
            QrPreview.show(this, PhotosLink.validate(saved), true);
        } catch (IllegalArgumentException | IllegalStateException e) {
            status.setText(R.string.qr_error);
        }
    }
    private void photosMenu(LocalMedia.Clip clip) {
        String saved = photosLinks.get(clip.id());
        List<String> actions = new ArrayList<>();
        actions.add(getString(R.string.open_photos));
        if (!saved.isEmpty()) {
            actions.add(getString(R.string.share_photos_link));
            actions.add(getString(R.string.whatsapp_draft));
        }
        if (!BuildConfig.STORE && XposedStatus.isModuleLoaded())
            actions.add(getString(R.string.xposed_create_link));
        MaterialUi.dialog(this).setTitle(R.string.photos_link_action)
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    if (which == 0) openPhotos();
                    else if (!BuildConfig.STORE && XposedStatus.isModuleLoaded()
                            && which == actions.size()-1) confirmXposedPhotos(clip);
                    else if (which == 1) confirmPhotosLink(saved);
                    else whatsappDraft(clip, saved);
                }).setNegativeButton(android.R.string.cancel, null).show();
    }
    private void confirmXposedPhotos(LocalMedia.Clip clip) {
        MaterialUi.dialog(this).setTitle(R.string.xposed_create_link)
                .setMessage(getString(R.string.xposed_photos_confirmation,clip.name()))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,(d,w) -> {
                    try {
                        photosOperationVideo = clip.id(); photosOperationName = clip.name();
                        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(clip.id()),"video/*")
                                .setPackage(PhotosAdapter.PACKAGE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                .putExtra(XposedProviderActions.OP,XposedProviderActions.PHOTOS);
                        startActivityForResult(i,XposedProviderActions.PHOTOS_REQUEST);
                    } catch (ActivityNotFoundException | SecurityException failure) {
                        photosOperationVideo = null; photosOperationName = null;
                        status.setText(R.string.photos_unavailable);
                    }
                }).show();
    }
    private void whatsappDraft(LocalMedia.Clip clip, String link) {
        
        List<String> numbers = new ArrayList<>();
        for (String label : recipients.get(clip.id())) {
            try { numbers.add("+" + WhatsAppRecipient.digits(label)); }
            catch (IllegalArgumentException ignored) { /* Name or local number requires manual entry. */ }
        }
        PhonePrefixField field = new PhonePrefixField(this, numbers.size() == 1 ? numbers.get(0) : null);
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(this)
                .setTitle(R.string.whatsapp_draft).setMessage(R.string.whatsapp_number_message)
                .setView(field.view).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    try {
                        String number = "+" + WhatsAppRecipient.digits(field.value());
                        PhotosLink.validate(link);
                        dialog.dismiss();
                        confirmWhatsApp(clip.id(), number, link);
                    } catch (IllegalArgumentException e) { status.setText(R.string.whatsapp_number_invalid); }
                }));
        dialog.show();
    }
    private void confirmWhatsApp(String video, String number, String link) {
        MaterialUi.dialog(this).setTitle(R.string.whatsapp_draft)
                .setMessage(getString(R.string.whatsapp_confirmation, number))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.queue_add, (d, w) -> enqueue(video, number, link)).show();
    }
    private void enqueue(String video, String number, String link) {
        try {
            boolean added = new DeliveryStore(this).add(DeliveryRequest.associateLink(
                    DeliveryRequest.capture(video, DeliveryChannel.WHATSAPP_DRAFT, number,
                            System.currentTimeMillis()), link));
            status.setText(added ? R.string.queue_added : R.string.queue_duplicate);
            navigation.setSelectedItemId(BeatDropNavigation.QUEUE);
        } catch (IllegalStateException | IllegalArgumentException e) { status.setText(R.string.queue_error); }
    }
    private void openPhotos() {
        Intent launch = PhotosAdapter.open(this);
        if (launch == null) { status.setText(R.string.photos_unavailable); return; }
        try { startActivity(launch); }
        catch (ActivityNotFoundException | SecurityException e) { status.setText(R.string.photos_unavailable); }
    }
    private void editPhotosLink(LocalMedia.Clip clip) { EditText field = new EditText(this);
        
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setSingleLine(true);
        field.setText(photosLinks.get(clip.id()));
        field.setHint(R.string.photos_link_hint);
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(this)
                .setTitle(R.string.save_photos_link).setMessage(R.string.photos_link_message)
                .setView(MaterialUi.field(this, field, R.string.photos_link_hint)).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    try {
                        photosLinks.save(clip.id(), field.getText().toString());
                        renderRows(); updateStatus(); dialog.dismiss();
                    } catch (IllegalArgumentException e) { field.setError(getString(R.string.photos_link_invalid)); }
                }));
        dialog.show();
    }
    private void confirmPhotosLink(String link) {
        MaterialUi.dialog(this).setTitle(R.string.share_photos_link)
                .setMessage(R.string.photos_share_confirmation)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.share_photos_link, (d, w) -> {
                    try { startActivity(Intent.createChooser(PhotosAdapter.shareLink(link),
                            getString(R.string.share_photos_link))); }
                    catch (ActivityNotFoundException | SecurityException | IllegalArgumentException e) {
                        status.setText(R.string.photos_link_invalid);
                    }
                }).show();
    }

    private String librarySummary(int shown, int markedAvailable, int unavailable) {
        String summary = getResources().getQuantityString(R.plurals.videos_count, shown, shown)
                + " · " + getResources().getQuantityString(
                        R.plurals.marked_count, markedAvailable, markedAvailable);
        if (unavailable > 0) summary += " · " + getResources().getQuantityString(
                R.plurals.unavailable_count, unavailable, unavailable);
        return summary;
    }
    private void refreshMarkedBar() {
        if (markedBar == null) return;
        int total = selection == null ? 0 : selection.snapshot().size();
        int unavailable = 0;
        // Without video access nothing is "unavailable" yet: unknown files
        // must never become removable marks.
        if (selection != null && hasFullAccess()) {
            Set<String> visible = available();
            for (String id : selection.snapshot()) if (!visible.contains(id)) unavailable++;
        }
        int count = total - unavailable;
        boolean show = total > 0 && activeTab == BeatDropNavigation.HOME;
        markedBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        // Count only videos actually on the phone; unavailable marks are
        // explained and clearable inline, never silently counted.
        markedAction.setText(getString(R.string.choose_recipients_count, count));
        markedAction.setEnabled(count > 0 && hasFullAccess());
        markedUnavailable.setVisibility(unavailable > 0 ? View.VISIBLE : View.GONE);
        if (unavailable > 0) markedUnavailable.setText(getResources().getQuantityString(
                R.plurals.marked_unavailable, unavailable, unavailable));
        clearUnavailable.setVisibility(unavailable > 0 ? View.VISIBLE : View.GONE);
        byRecipient.setVisibility(recipientGroups().isEmpty() ? View.GONE : View.VISIBLE);
    }
    private void chooseMarkedRecipients() {
        java.util.Set<String> marked = new java.util.HashSet<>(selection.snapshot());
        List<LocalMedia.Clip> chosen = new ArrayList<>();
        for (LocalMedia.Clip clip : allClips) if (marked.contains(clip.id())) chosen.add(clip);
        if (!chosen.isEmpty()) chooseDeliveryChannel(chosen);
    }
    private void chooseDeliveryChannel(LocalMedia.Clip clip) {
        chooseDeliveryChannel(List.of(clip));
    }
    private void chooseDeliveryChannel(List<LocalMedia.Clip> clips) {
        // setMessage + setItems collapses the list to zero height when
        // the message is long: the recipient dialog showed title,
        // message and Cancel with no channel rows at emulator height.
        // The message and the channel rows therefore share one
        // scrollable custom view, so every row stays reachable.
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int inset = MaterialUi.dp(this, 24);
        content.setPaddingRelative(inset, MaterialUi.dp(this, 8), inset, 0);
        // One-word icon rows; the explanation is a single hint line.
        // Channel detail (e.g. the Instagram Muse handoff) lives in
        // that channel's own capture dialog, not here.
        TextView message = new TextView(this);
        message.setText(R.string.choose_how);
        MaterialUi.secondary(message);
        content.addView(message);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(this)
                .setTitle(R.string.delivery_add_recipient)
                .setView(scroll)
                .setNegativeButton(android.R.string.cancel, null).create();
        // Category grid: 2x2 icon+word cards, glanceable, no list.
        LinearLayout gridRow = null;
        for (DeliveryChannel channel : DeliveryChannel.values()) {
            if (gridRow == null || gridRow.getChildCount() == 2) {
                gridRow = new LinearLayout(this);
                content.addView(gridRow, MaterialUi.spaced(this, 8));
            }
            MaterialButton row = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            row.setId(R.id.delivery_channel_row);
            row.setText(channelLabel(channel));
            row.setIconResource(channelIcon(channel));
            row.setIconSize(MaterialUi.dp(this, 28));
            row.setIconPadding(MaterialUi.dp(this, 8));
            row.setIconGravity(com.google.android.material.button.MaterialButton
                    .ICON_GRAVITY_TEXT_TOP);
            row.setAllCaps(false);
            row.setCornerRadius(MaterialUi.dp(this, 20));
            row.setOnClickListener(v -> {
                dialog.dismiss();
                captureDelivery(clips, channel);
            });
            LinearLayout.LayoutParams cell =
                    new LinearLayout.LayoutParams(0, MaterialUi.dp(this, 88), 1);
            if (gridRow.getChildCount() > 0)
                cell.setMarginStart(MaterialUi.dp(this, 8));
            gridRow.addView(row, cell);
        }
        dialog.show();
    }
    private int channelLabel(DeliveryChannel channel) {
        return switch (channel) {
            case QR -> R.string.delivery_channel_qr;
            case INSTAGRAM -> R.string.delivery_channel_instagram;
            case WHATSAPP_DRAFT -> R.string.delivery_channel_whatsapp;
            case EMAIL -> R.string.delivery_channel_email;
        };
    }
    private int channelIcon(DeliveryChannel channel) {
        return switch (channel) {
            case QR -> R.drawable.ic_channel_qr;
            case INSTAGRAM -> R.drawable.ic_channel_instagram;
            case WHATSAPP_DRAFT -> R.drawable.ic_channel_whatsapp;
            case EMAIL -> R.drawable.ic_channel_email;
        };
    }
    /** QR tap: queue first, then reserve the Firebase QR and show its image. */
    private void showQrAfterQueue(String id) {
        if (id == null) { status.setText(R.string.queue_error); return; }
        boolean[] qrShown = {false}; try { ManagedQrSync local = new ManagedQrSync(this); ManagedQr.Entry localEntry = local.get(id); if (localEntry == null) { local.create(id, ManagedQr.DEFAULT_ORIGIN, ""); localEntry = local.get(id); } if (localEntry != null) { QrPreview.show(this, localEntry.previewUrl(), localEntry.state() == ManagedQr.State.READY); qrShown[0] = true; } } catch (Exception ignored) { status.setText(R.string.queue_error); }
        worker.execute(() -> {
            ManagedQr.Entry entry = null;
            try {
                ManagedQrSync sync = new ManagedQrSync(this);
                entry = sync.get(id);
                if (entry == null) { sync.create(id, ManagedQr.DEFAULT_ORIGIN, ""); entry = sync.get(id); }
                if (entry.state() != ManagedQr.State.PENDING
                        && entry.state() != ManagedQr.State.READY) {
                    entry = sync.perform(id, ManagedQr.Action.RESERVE, "");
                }
            } catch (java.io.IOException | org.json.JSONException | RuntimeException ignored) {
                // Queue keeps the item; Queue auto-sync retries reservation.
            }
            ManagedQr.Entry ready = entry;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (ready != null && (ready.state() == ManagedQr.State.PENDING
                        || ready.state() == ManagedQr.State.READY)) {
                    if (!qrShown[0]) QrPreview.show(this, ready.previewUrl(),
                            ready.state() == ManagedQr.State.READY);
                }
            });
        });
    }

    private void captureDelivery(List<LocalMedia.Clip> clips, DeliveryChannel channel) {
        if (channel == DeliveryChannel.QR) { try { String firstId = null; for (LocalMedia.Clip clip : clips) { String id = new QrIdentityStore(this).getOrCreate(clip.id()); if (firstId == null) firstId = id; enqueueDelivery(clip, DeliveryRequest.captureWithId(id, clip.id(), channel, null, System.currentTimeMillis())); } showQrAfterQueue(firstId); } catch (IllegalArgumentException | IllegalStateException e) { status.setText(R.string.queue_error); } return; }
        int hint = switch (channel) {
            case INSTAGRAM -> R.string.delivery_instagram_hint;
            case WHATSAPP_DRAFT -> R.string.whatsapp_number_hint;
            case EMAIL -> R.string.delivery_email_hint;
            case QR -> R.string.delivery_channel_qr;
        };
        // General InfoDialog: add/remove recipient rows, any channel.
        new InfoDialog.Builder(this)
                .title(channelLabel(channel))
                .hint(hint)
                .multi(true)
                .inputType(switch (channel) {
                    case INSTAGRAM -> InputType.TYPE_CLASS_TEXT;
                    case WHATSAPP_DRAFT -> InputType.TYPE_CLASS_PHONE;
                    case EMAIL -> InputType.TYPE_CLASS_TEXT
                            | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
                    case QR -> InputType.TYPE_CLASS_TEXT;
                })
                .validator(value -> {
                    try {
                        channel.normalizeIdentifier(value);
                        return null;
                    } catch (IllegalArgumentException e) {
                        return getString(R.string.delivery_identifier_invalid);
                    }
                })
                .onSave(values -> {
                    for (String value : values) {
                        String identifier = channel.normalizeIdentifier(value);
                        for (LocalMedia.Clip clip : clips)
                            enqueueDelivery(clip, DeliveryRequest.capture(
                                    clip.id(), channel, identifier,
                                    System.currentTimeMillis()));
                    }
                })
                .build().show();
    }
    private void enqueueDelivery(LocalMedia.Clip clip, DeliveryRequest.Item item) {
        try {
            boolean added = new DeliveryStore(this).add(item);
            selection.setMarked(clip.id(), true);
            marks.save(selection);
            renderRows(); updateStatus();
            status.setText(added ? R.string.delivery_added : R.string.queue_duplicate);
        } catch (IllegalArgumentException | IllegalStateException e) {
            status.setText(R.string.queue_error);
        }
    }
    private void chooseRecipient() {
        List<String> reviewedMarks = selection.snapshot();
        Map<String, List<String>> groups = recipientGroups();
        List<String> names = new ArrayList<>(groups.keySet());
        if (names.isEmpty()) return;
        MaterialUi.dialog(this).setTitle(R.string.share_by_recipient)
                .setItems(names.stream().map(name -> getString(R.string.recipient_group, name, groups.get(name).size()))
                        .toArray(CharSequence[]::new), (dialog, which) -> {
                    String name = names.get(which);
                    List<String> ids = groups.get(name);
                    java.util.function.BooleanSupplier current = () -> !busy && hasAccess()
                            && selection.matchesRecipientReview(reviewedMarks, ids,
                                    recipientGroups().get(name), available());
                    if (!current.getAsBoolean()) {
                        status.setText(R.string.share_review_changed);
                        return;
                    }
                    MaterialUi.dialog(this).setTitle(R.string.share_by_recipient)
                            .setMessage(getString(R.string.recipient_share_confirmation, ids.size(), name))
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.share_video, (d, w) -> openShare(ids, current)).show();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }
    private void confirmClearUnavailable() {
        if (busy || !loadedFullLibrary || !hasFullAccess()) return;
        Set<String> visible = available();
        List<String> unavailable = new ArrayList<>();
        for (String id : selection.snapshot()) if (!visible.contains(id)) unavailable.add(id);
        if (unavailable.isEmpty()) return;
        MaterialUi.dialog(this).setTitle(R.string.clear_unavailable_marks)
                .setMessage(R.string.clear_unavailable_marks_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.clear_unavailable_marks, (d, w) -> {
                    if (!busy && hasFullAccess()) refreshLibrary(unavailable);
                }).show();
    }
    private void confirmClear() {
        MaterialUi.dialog(this).setTitle(R.string.clear_marks)
                .setMessage(R.string.clear_marks_message).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.clear_marks, (d, w) -> {
                    selection.clear(); marks.save(selection); renderRows(); updateStatus();
                }).show();
    }
    /**
     * Share review, redesigned (Eitan, 26 Dec): no excess text, no
     * numbered list, no single Preview button. A horizontal row of
     * video cards, each a mini player with a Pointify-style
     * play/pause marker on the thumbnail, and a checkbox selecting
     * what actually goes in the final send.
     */
    private void confirmShare() {
        List<String> ids = selection.snapshot();
        if (ids.isEmpty() || !selection.allAvailable(available()) || !hasAccess()) return;
        Map<String, LocalMedia.Clip> clipsById = reviewClipsById();
        java.util.Set<String> included = new java.util.LinkedHashSet<>(ids);
        LinearLayout content = MaterialUi.column(this);
        int inset = MaterialUi.dp(this, 24);
        content.setPaddingRelative(inset, MaterialUi.dp(this, 8), inset, 0);
        TextView summary = new TextView(this);
        MaterialUi.secondary(summary);
        Runnable refreshSummary = () -> {
            long duration = reviewDurationMillis(
                    new ArrayList<>(included), clipsById);
            summary.setText(getResources().getQuantityString(
                    R.plurals.share_marked_message, included.size(), included.size())
                    + (duration > 0 ? " \u00b7 " + elapsedVideoTime(duration) : ""));
        };
        refreshSummary.run(); summary.setGravity(android.view.Gravity.CENTER); summary.setTextAlignment(android.view.View.TEXT_ALIGNMENT_CENTER); content.setGravity(android.view.Gravity.CENTER_HORIZONTAL); content.setFocusable(true); content.setFocusableInTouchMode(true);
        content.addView(summary);
        android.widget.HorizontalScrollView strip =
                new android.widget.HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(true); strip.setScrollbarFadingEnabled(false); strip.setFocusable(false); strip.setFocusableInTouchMode(false); strip.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS); strip.setFillViewport(true);
        LinearLayout cards = MaterialUi.column(this); cards.setGravity(android.view.Gravity.CENTER_HORIZONTAL); LinearLayout[] row = {null}; int[] cardIndex = {0};
        
        content.addView(cards, MaterialUi.spaced(this, 12));
        List<android.widget.VideoView> players = new ArrayList<>();
        for (String id : ids) {
            LocalMedia.Clip clip = clipsById.get(id);
            String name = clip == null || clip.name() == null
                    || clip.name().trim().isEmpty()
                    ? getString(R.string.unnamed_video) : clip.name();
            LinearLayout card = MaterialUi.column(this);
            int screenDp = (int) (getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density); int cardWidth = MaterialUi.dp(this, Math.max(96, (Math.min(screenDp, 560) - 140) / 2)); card.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams cardParams =
                    new LinearLayout.LayoutParams(cardWidth, -2);
            if (cardIndex[0] % 2 == 1)
                cardParams.setMarginStart(MaterialUi.dp(this, 12));
            if (cardIndex[0] % 2 == 0) { row[0] = new LinearLayout(this); row[0].setOrientation(LinearLayout.HORIZONTAL); row[0].setGravity(android.view.Gravity.CENTER_HORIZONTAL); LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2); if (cardIndex[0] > 0) rowParams.topMargin = MaterialUi.dp(this, 12); cards.addView(row[0], rowParams); } row[0].addView(card, cardParams); cardIndex[0]++;
            android.widget.FrameLayout stage = new android.widget.FrameLayout(this);
            int stageHeight = cardWidth * 122 / 216;
            card.addView(stage, new LinearLayout.LayoutParams(-1, stageHeight));
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setImageResource(R.drawable.ic_nav_videos);
            thumb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            thumb.setScaleType(ImageView.ScaleType.FIT_CENTER); stage.addView(thumb, new android.widget.FrameLayout.LayoutParams(-1, -1));
            loadThumbnail(id, thumb);
            android.widget.VideoView player = new android.widget.VideoView(this);
            player.setVisibility(View.GONE);
            stage.addView(player, new android.widget.FrameLayout.LayoutParams(-1, -1));
            players.add(player); card.addView(miniSeekBar(player, name), new LinearLayout.LayoutParams(-1, MaterialUi.dp(this, 36)));
            MaterialButton marker = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            marker.setIconResource(R.drawable.ic_play);
            marker.setIconSize(MaterialUi.dp(this, 24));
            marker.setIconPadding(0); marker.setGravity(android.view.Gravity.CENTER); marker.setFocusable(false); marker.setFocusableInTouchMode(false); marker.setIconGravity(com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START); marker.setFocusable(false); marker.setFocusableInTouchMode(false);
            marker.setCornerRadius(MaterialUi.dp(this, 999));
            marker.setPadding(0, 0, 0, 0);
            marker.setMinWidth(0); marker.setMinimumWidth(0);
            marker.setInsetTop(0); marker.setInsetBottom(0);
            marker.setContentDescription(
                    getString(R.string.review_preview_play) + ": " + name);
            int markerSize = MaterialUi.dp(this, 48);
            android.widget.FrameLayout.LayoutParams markerParams =
                    new android.widget.FrameLayout.LayoutParams(markerSize, markerSize,
                            android.view.Gravity.CENTER);
            stage.addView(marker, markerParams);
            boolean[] prepared = {false};
            marker.setOnClickListener(v -> {
                if (player.isPlaying()) {
                    player.pause();
                    marker.setIconResource(R.drawable.ic_play);
                    marker.setContentDescription(
                            getString(R.string.review_preview_play) + ": " + name);
                    return;
                }
                for (android.widget.VideoView other : players)
                    if (other != player && other.isPlaying()) other.pause();
                thumb.setVisibility(View.GONE);
                player.setVisibility(View.VISIBLE);
                if (!prepared[0]) {
                    prepared[0] = true;
                    player.setVideoURI(Uri.parse(id));
                    player.setOnPreparedListener(media -> player.start());
                } else player.start();
                marker.setIconResource(R.drawable.ic_pause);
                marker.setContentDescription(
                        getString(R.string.review_preview_pause) + ": " + name);
            });
            player.setOnCompletionListener(media -> {
                marker.setIconResource(R.drawable.ic_play);
                marker.setContentDescription(
                        getString(R.string.review_preview_replay) + ": " + name);
            });
            TextView title = new TextView(this);
            title.setText(name); title.setGravity(android.view.Gravity.CENTER); title.setTextAlignment(android.view.View.TEXT_ALIGNMENT_CENTER);
            MaterialUi.rowTitle(title);
            title.setMaxLines(1);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(title, MaterialUi.spaced(this, 8));
            com.google.android.material.checkbox.MaterialCheckBox include =
                    new com.google.android.material.checkbox.MaterialCheckBox(this);
            MaterialUi.body(include);
            include.setText(R.string.share_include); include.setGravity(android.view.Gravity.CENTER_VERTICAL); LinearLayout.LayoutParams includeParams = new LinearLayout.LayoutParams(-2, -2); includeParams.gravity = android.view.Gravity.CENTER_HORIZONTAL; include.setLayoutParams(includeParams); include.setFocusable(false); include.setFocusableInTouchMode(false);
            include.setChecked(true);
            include.setContentDescription(
                    getString(R.string.share_include) + ": " + name);
            include.setOnCheckedChangeListener((b, checked) -> {
                if (checked) included.add(id); else included.remove(id);
                refreshSummary.run();
            });
            card.addView(include);
        }
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(this)
                .setTitle(R.string.share_marked)
                .setView(content)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.share_qr, null).setPositiveButton(R.string.share_videos, null).create();
        content.post(() -> { if (getCurrentFocus() != null) getCurrentFocus().clearFocus(); content.requestFocus(); dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { if (included.isEmpty() || !shareReviewIsCurrent(ids)) return; List<LocalMedia.Clip> send = new ArrayList<>(); for (String id : ids) if (included.contains(id) && clipsById.get(id) != null) send.add(clipsById.get(id)); dialog.dismiss(); captureDelivery(send, DeliveryChannel.QR); }); dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { if (included.isEmpty() || !shareReviewIsCurrent(ids)) return; java.util.List<LocalMedia.Clip> send = new java.util.ArrayList<>(); for (LocalMedia.Clip clip : reviewClipsById().values()) if (included.contains(clip.id())) send.add(clip); dialog.dismiss(); captureDelivery(send, DeliveryChannel.QR); }); }); dialog.setOnShowListener(ignored -> dialog.getButton(
                androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    if (included.isEmpty() || !shareReviewIsCurrent(ids)) return;
                    List<String> send = new ArrayList<>();
                    for (String id : ids) if (included.contains(id)) send.add(id);
                    dialog.dismiss();
                    openShare(send);
                }));
        dialog.setOnDismissListener(d -> {
            for (android.widget.VideoView player : players) player.stopPlayback();
        });
        dialog.show();
    }
    private void chooseMarkToRemove(List<String> ids) {
        if (!shareReviewIsCurrent(ids)) return;
        List<String> names = shareReviewNames(ids, reviewClipsById());
        CharSequence[] choices = new CharSequence[names.size()];
        for (int i = 0; i < names.size(); i++) {
            choices[i] = getString(R.string.review_remove_mark_item, i + 1, names.get(i));
        }
        MaterialUi.dialog(this).setTitle(R.string.review_remove_mark_title)
                .setNeutralButton(R.string.review_reverse_order, (d, w) -> reverseReviewOrder(ids))
                .setPositiveButton(R.string.review_preview_video, (d, w) -> chooseVideoToPreview(ids))
                .setItems(choices, (dialog, which) -> removeReviewedMark(ids, which))
                .setNegativeButton(R.string.back_to_share_review, (d, w) -> resumeShareReview(ids))
                .setOnCancelListener(d -> resumeShareReview(ids))
                .show();
    }
    private void chooseVideoToPreview(List<String> ids) {
        if (!shareReviewIsCurrent(ids)) return;
        CharSequence[] names = shareReviewNames(ids, reviewClipsById()).toArray(new CharSequence[0]);
        MaterialUi.dialog(this).setTitle(R.string.review_preview_video)
                .setItems(names, (d, which) -> previewReviewedVideo(ids, which, names[which]))
                .setNegativeButton(R.string.back_to_share_review, (d, w) -> resumeShareReview(ids))
                .setOnCancelListener(d -> resumeShareReview(ids))
                .show();
    }
    private void previewReviewedVideo(List<String> ids, int position, CharSequence name) {
        if (!shareReviewIsCurrent(ids)) return;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int inset = MaterialUi.dp(this, 24);
        content.setPaddingRelative(inset, 0, inset, MaterialUi.dp(this, 8));
        android.widget.VideoView player = new android.widget.VideoView(this);
        player.setId(R.id.video_preview_surface);
        player.setContentDescription(getString(R.string.review_preview_video));
        TextView playbackStatus = new TextView(this);
        playbackStatus.setText(R.string.review_preview_loading);
        MaterialUi.caption(playbackStatus);
        playbackStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        playbackStatus.setGravity(android.view.Gravity.CENTER);
        var viewport = new android.widget.FrameLayout(this);
        viewport.addView(player, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER));
        content.addView(viewport, new LinearLayout.LayoutParams(-1, MaterialUi.dp(this, 180)));
        content.addView(playbackStatus);
        Button playback = new MaterialButton(this);
        playback.setText(R.string.review_preview_play);
        playback.setSingleLine(true);
        LinearLayout.LayoutParams playbackParams=new LinearLayout.LayoutParams(-2,-2);
        playbackParams.gravity=android.view.Gravity.CENTER_HORIZONTAL;
        content.addView(playback,playbackParams);
        playback.setEnabled(false);
        playback.setOnClickListener(v -> {
            if (player.isPlaying()) {
                player.pause();
                playback.setText(R.string.review_preview_play);
            } else {
                playbackStatus.setText(R.string.review_preview_ready);
                player.start();
                playback.setText(R.string.review_preview_pause);
            }
        });
        var dialog = MaterialUi.dialog(this).setTitle(name).setView(content)
                .setNegativeButton(R.string.back_to_share_review, null).create();
        dialog.setOnDismissListener(d -> {
            player.stopPlayback();
            if (!isFinishing() && !isDestroyed() && shareReviewIsCurrent(ids)) confirmShare();
        });
        player.setOnPreparedListener(media -> {
            playbackStatus.setText(R.string.review_preview_ready);
            playback.setEnabled(true);
        });
        player.setOnCompletionListener(media -> {
            playbackStatus.setText(R.string.review_preview_finished);
            playback.setText(R.string.review_preview_replay);
        });
        player.setOnErrorListener((media, what, extra) -> {
            playbackStatus.setText(R.string.video_unavailable);
            playback.setEnabled(false);
            return true;
        });
        dialog.show();
        player.setVideoURI(Uri.parse(ids.get(position)));
    }
    private void reverseReviewOrder(List<String> ids) {
        if (!shareReviewIsCurrent(ids)) return;
        selection.clear();
        for (int i = ids.size() - 1; i >= 0; i--) selection.setMarked(ids.get(i), true);
        marks.save(selection);
        renderRows();
        updateStatus();
        confirmShare();
    }
    private void removeReviewedMark(List<String> ids, int index) {
        if (!shareReviewIsCurrent(ids)) return;
        selection.setMarked(ids.get(index), false);
        marks.save(selection);
        renderRows();
        updateStatus();
        if (ids.size() > 1) confirmShare();
    }
    private void resumeShareReview(List<String> ids) {
        if (shareReviewIsCurrent(ids)) confirmShare();
        else if (!busy && page == BeatDropNavigation.HOME) status.setText(R.string.share_review_changed);
    }
    private boolean shareReviewIsCurrent(List<String> ids) {
        return !busy && hasAccess() && selection.matchesReview(ids, available());
    }
    private String shareReviewMessage(List<String> ids) {
        StringBuilder message = new StringBuilder(getResources().getQuantityString(
                R.plurals.share_marked_message, ids.size(), ids.size()));
        Map<String, LocalMedia.Clip> clipsById = reviewClipsById();
        long duration = reviewDurationMillis(ids, clipsById);
        if (duration > 0) {
            message.append("\n").append(getString(R.string.share_review_total_duration, elapsedVideoTime(duration)));
        }
        message.append("\n");
        List<String> names = shareReviewNames(ids, clipsById);
        for (int i = 0; i < names.size(); i++) {
            message.append("\n").append(getString(R.string.review_remove_mark_item, i + 1, names.get(i)));
        }
        return message.toString();
    }
    private Map<String, LocalMedia.Clip> reviewClipsById() {
        Map<String, LocalMedia.Clip> clipsById = new HashMap<>();
        for (LocalMedia.Clip clip : allClips) clipsById.put(clip.id(), clip);
        return clipsById;
    }
    private static String elapsedVideoTime(long positiveMillis) {
        return android.text.format.DateUtils.formatElapsedTime(1 + (positiveMillis - 1) / 1000);
    }
    private static long reviewDurationMillis(List<String> ids, Map<String, LocalMedia.Clip> clipsById) {
        long total = 0;
        for (String id : ids) {
            LocalMedia.Clip clip = clipsById.get(id);
            if (clip == null || clip.durationMillis() <= 0 || clip.durationMillis() > Long.MAX_VALUE - total) {
                return 0;
            }
            total += clip.durationMillis();
        }
        return total;
    }
    private List<String> shareReviewNames(List<String> ids, Map<String, LocalMedia.Clip> clipsById) {
        List<String> names = new ArrayList<>();
        for (String id : ids) {
            LocalMedia.Clip clip = clipsById.get(id);
            String name = clip == null || clip.name() == null
                    ? "" : clip.name().replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").trim();
            if (name.isEmpty()) name = getString(R.string.unnamed_video);
            names.add(name);
        }
        return names;
    }
    private boolean cancelPendingLibraryShare() {
        if (pendingLibraryShare == null) return false;
        pendingLibraryShare = null;
        busy = false;
        return true;
    }
    private boolean finishLibraryShare(Object request) {
        if (isFinishing() || isDestroyed() || pendingLibraryShare != request) return false;
        cancelPendingLibraryShare();
        updateStatus();
        return true;
    }
    private void openShare(List<String> ids) {
        openShare(ids, () -> shareReviewIsCurrent(ids));
    }
    private void openShare(List<String> ids, java.util.function.BooleanSupplier reviewCurrent) {
        if (busy || page != BeatDropNavigation.HOME) return;
        if (!reviewCurrent.getAsBoolean()) {
            status.setText(R.string.share_review_changed);
            return;
        }
        Object request = new Object();
        pendingLibraryShare = request;
        busy = true; updateStatus();
        worker.execute(() -> {
            try {
                LocalMedia.verifyReadable(getContentResolver(), ids);
            } catch (java.io.IOException | SecurityException error) {
                runOnUiThread(() -> {
                    if (finishLibraryShare(request)) refreshLibrary(List.of(), reviewCurrent);
                });
                return;
            }
            try {
                Intent send = LocalShare.intent(ids, getString(R.string.share_marked));
                runOnUiThread(() -> {
                    if (!finishLibraryShare(request)) return;
                    if (!reviewCurrent.getAsBoolean()) {
                        status.setText(R.string.share_review_changed);
                        return;
                    }
                    try {
                        startActivity(Intent.createChooser(send, getString(R.string.share_marked)));
                        status.setText(R.string.share_opened);
                    } catch (ActivityNotFoundException e) { status.setText(R.string.no_share_app); }
                    catch (SecurityException e) { status.setText(R.string.video_unavailable); }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (finishLibraryShare(request)) status.setText(R.string.video_unavailable);
                });
            }
        });
    }
    /** Recipients assigned to one video, grouped by channel, each removable/editable. */
    private void showAssignedRecipients(LocalMedia.Clip clip) {
        List<DeliveryRequest.Item> items = deliveriesByVideo()
                .getOrDefault(clip.id(), List.of()).stream()
                .filter(item -> item.state() != DeliveryRequest.State.CANCELLED)
                .toList();
        LinearLayout content = MaterialUi.column(this);
        int inset = MaterialUi.dp(this, 24);
        content.setPaddingRelative(inset, MaterialUi.dp(this, 8), inset, 0);
        if (items.isEmpty())
            content.addView(MaterialUi.body(this, R.string.assigned_none));
        for (DeliveryChannel channel : DeliveryChannel.values()) {
            List<DeliveryRequest.Item> group = items.stream()
                    .filter(item -> item.channel() == channel).toList();
            if (group.isEmpty()) continue;
            content.addView(MaterialUi.sectionTitle(this, channelLabel(channel)),
                    MaterialUi.spaced(this, 12));
            for (DeliveryRequest.Item item : group)
                content.addView(recipientRow(clip, item, true), MaterialUi.spaced(this, 4));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(this)
                .setTitle(R.string.assigned_recipients)
                .setView(scroll)
                .setNegativeButton(R.string.close, null).create();
        // Refresh replaces this dialog, never stacks a second copy:
        // Back/Close from edit returns here, Close here exits.
        assignedDialog = dialog;
        dialog.show();
    }

    /** One assigned recipient: identifier, link state, Edit and Remove. */
    private View recipientRow(LocalMedia.Clip clip, DeliveryRequest.Item item,
            boolean showLinkState) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView label = new TextView(this);
        String text = item.channel().display(item.identifier());
        if (showLinkState)
            text += " \u00b7 " + (item.link() == null
                    ? getString(R.string.clip_link_pending) : item.link());
        label.setText(text);
        MaterialUi.secondary(label);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        boolean locked = item.state() == DeliveryRequest.State.AWAITING_APPROVAL
                || item.state() == DeliveryRequest.State.REVIEW_REQUIRED
                || item.state() == DeliveryRequest.State.SENT;
        if (!locked && item.channel() != DeliveryChannel.QR) {
            Button edit = outlinedAction(R.string.edit_recipient,
                    () -> editRecipient(clip, item));
            edit.setContentDescription(getString(R.string.edit_recipient) + ": " + text);
            row.addView(edit);
        }
        if (!locked) {
            Button remove = outlinedAction(R.string.info_remove,
                    () -> removeRecipient(clip, item));
            remove.setContentDescription(getString(R.string.info_remove) + ": " + text);
            LinearLayout.LayoutParams removeParams =
                    new LinearLayout.LayoutParams(-2, -2);
            removeParams.setMarginStart(MaterialUi.dp(this, 8));
            row.addView(remove, removeParams);
        }
        return row;
    }

    /** Unlink one recipient from this video; works while the link is pending. */
    private void removeRecipient(LocalMedia.Clip clip, DeliveryRequest.Item item) {
        try {
            new DeliveryStore(this).remove(item);
            renderRows(); updateStatus();
            if (assignedDialog != null) assignedDialog.dismiss();
            showAssignedRecipients(clip);
        } catch (IllegalStateException e) {
            status.setText(R.string.queue_error);
        }
    }

    /** Change channel and/or identifier for one assigned recipient. */
    private void editRecipient(LocalMedia.Clip clip, DeliveryRequest.Item item) {
        DeliveryChannel[] channels = {DeliveryChannel.INSTAGRAM,
                DeliveryChannel.WHATSAPP_DRAFT, DeliveryChannel.EMAIL};
        String[] labels = new String[channels.length];
        for (int i = 0; i < channels.length; i++)
            labels[i] = getString(channelLabel(channels[i]));
        int current = java.util.Arrays.asList(channels).indexOf(item.channel());
        MaterialUi.dialog(this).setTitle(R.string.edit_recipient)
                .setSingleChoiceItems(labels, Math.max(current, 0), (dialog, which) -> {
                    dialog.dismiss();
                    editRecipientIdentifier(clip, item, channels[which]);
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void editRecipientIdentifier(LocalMedia.Clip clip,
            DeliveryRequest.Item item, DeliveryChannel channel) { EditText field = new EditText(this);
        
        field.setSingleLine(true);
        field.setInputType(switch (channel) {
            case INSTAGRAM -> InputType.TYPE_CLASS_TEXT;
            case WHATSAPP_DRAFT -> InputType.TYPE_CLASS_PHONE;
            case EMAIL -> InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
            case QR -> InputType.TYPE_CLASS_TEXT;
        });
        if (channel == item.channel()) field.setText(item.identifier());
        int hint = switch (channel) {
            case INSTAGRAM -> R.string.delivery_instagram_hint;
            case WHATSAPP_DRAFT -> R.string.whatsapp_number_hint;
            case EMAIL -> R.string.delivery_email_hint;
            case QR -> R.string.delivery_channel_qr;
        };
        field.setContentDescription(getString(hint));
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(this)
                .setTitle(R.string.edit_recipient)
                .setView(MaterialUi.field(this, field, hint))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save_recipient, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(
                androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    try {
                        String identifier = channel.normalizeIdentifier(
                                field.getText().toString());
                        DeliveryRequest.Item next = new DeliveryRequest.Item(
                                item.id(), item.video(), channel, identifier,
                                item.consentEpochMillis(), item.link(),
                                item.state(), item.attempts());
                        new DeliveryStore(this).replaceRecipient(item, next);
                        dialog.dismiss();
                        renderRows(); updateStatus();
                        if (assignedDialog != null) assignedDialog.dismiss();
                        showAssignedRecipients(clip);
                    } catch (IllegalArgumentException e) {
                        field.setError(getString(R.string.delivery_identifier_invalid));
                    } catch (IllegalStateException e) {
                        field.setError(getString(R.string.queue_duplicate));
                    }
                }));
        dialog.show();
    }

    /** What's already linked for one video, grouped by category, removable. */
    private void showLinked(LocalMedia.Clip clip, List<DeliveryRequest.Item> items) {
        LinearLayout content = MaterialUi.column(this);
        int inset = MaterialUi.dp(this, 24);
        content.setPaddingRelative(inset, MaterialUi.dp(this, 8), inset, 0);
        String saved = photosLinks.get(clip.id());
        List<DeliveryRequest.Item> live = items.stream()
                .filter(item -> item.state() != DeliveryRequest.State.CANCELLED)
                .toList();
        if (live.isEmpty() && saved.isEmpty())
            content.addView(MaterialUi.body(this, R.string.linked_none));
        for (DeliveryChannel channel : DeliveryChannel.values()) {
            List<DeliveryRequest.Item> group = live.stream()
                    .filter(item -> item.channel() == channel).toList();
            if (group.isEmpty()) continue;
            content.addView(MaterialUi.sectionTitle(this, channelLabel(channel)),
                    MaterialUi.spaced(this, 12));
            for (DeliveryRequest.Item item : group)
                content.addView(recipientRow(clip, item, true), MaterialUi.spaced(this, 4));
        }
        if (!saved.isEmpty()) {
            content.addView(MaterialUi.sectionTitle(this,
                    R.string.photos_link_action), MaterialUi.spaced(this, 12));
            TextView row = new TextView(this);
            row.setText(saved);
            MaterialUi.secondary(row);
            content.addView(row, MaterialUi.spaced(this, 4));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(this)
                .setTitle(R.string.linked_title)
                .setView(scroll)
                .setNegativeButton(R.string.close, null).create();
        assignedDialog = dialog;
        dialog.show();
    }
        /** Seekbar for a mini player: scrub within the video. */
    private android.widget.SeekBar miniSeekBar(android.widget.VideoView player, String name) {
        android.widget.SeekBar seek = new android.widget.SeekBar(this);
        seek.setMax(1000); seek.setFocusable(false); seek.setFocusableInTouchMode(false);
        seek.setEnabled(false);
        seek.setContentDescription(getString(R.string.mini_player_seek,
                name == null ? getString(R.string.unnamed_video) : name));
        boolean[] scrubbing = {false};
        seek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                int duration = player.getDuration();
                                if (duration > 0) player.seekTo((int) ((long) duration * progress / 1000));
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) { scrubbing[0] = true; }
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) { scrubbing[0] = false; }
        });
        android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable tick = new Runnable() {
            @Override public void run() {
                if (!seek.isAttachedToWindow()) return;
                int duration = player.getDuration();
                seek.setEnabled(duration > 0);
                if (duration > 0 && !scrubbing[0]) {
                    seek.setProgress((int) ((long) player.getCurrentPosition() * 1000 / duration));
                }
                                handler.postDelayed(this, 250);
            }
        };
        seek.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(android.view.View v) { handler.post(tick); }
            @Override public void onViewDetachedFromWindow(android.view.View v) { handler.removeCallbacks(tick); }
        });
        return seek;
    }
/** Play organized: here in a mini player, or externally. */
    private void playOptions(LocalMedia.Clip clip) {
        LinearLayout content = MaterialUi.column(this);
        int inset = MaterialUi.dp(this, 24);
        content.setPaddingRelative(inset, MaterialUi.dp(this, 8), inset, 0);
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(this)
                .setTitle(clip.name() == null ? getString(R.string.unnamed_video) : clip.name())
                .setView(content)
                .setNegativeButton(R.string.close, null).create();
        Object[][] actions = {
                {R.drawable.ic_play, getString(R.string.play_here),
                        (Runnable) () -> playHere(clip)},
                {R.drawable.ic_share, getString(R.string.play_externally),
                        (Runnable) () -> play(clip.id())},
        };
        for (Object[] action : actions) {
            MaterialButton row = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            row.setText((String) action[1]);
            row.setIconResource((Integer) action[0]);
            row.setIconSize(MaterialUi.dp(this, 24));
            row.setIconPadding(MaterialUi.dp(this, 12));
            row.setIconGravity(com.google.android.material.button.MaterialButton
                    .ICON_GRAVITY_TEXT_START);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL
                    | android.view.Gravity.START);
            row.setAllCaps(false);
            row.setCornerRadius(MaterialUi.dp(this, 16));
            Runnable run = (Runnable) action[2];
            row.setOnClickListener(v -> { dialog.dismiss(); run.run(); });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    -1, MaterialUi.dp(this, 52));
            params.bottomMargin = MaterialUi.dp(this, 8);
            content.addView(row, params);
        }
        dialog.show();
    }

    /** Mini player: video aspect-fit and centered, controls centered. */
    private void playHere(LocalMedia.Clip clip) {
        LinearLayout content = MaterialUi.column(this);
        int inset = MaterialUi.dp(this, 24);
        content.setPaddingRelative(inset, MaterialUi.dp(this, 8), inset, 0);
        android.widget.FrameLayout stage = new android.widget.FrameLayout(this);
        int stageHeight = MaterialUi.dp(this, 320);
        content.addView(stage, new LinearLayout.LayoutParams(-1, stageHeight));
        android.widget.VideoView player = new android.widget.VideoView(this);
        stage.addView(player, new android.widget.FrameLayout.LayoutParams(
                -2, -2, android.view.Gravity.CENTER));
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(android.view.Gravity.CENTER);
                content.addView(miniSeekBar(player, clip.name()),
                new LinearLayout.LayoutParams(-1, MaterialUi.dp(this, 40)));
        content.addView(controls, MaterialUi.spaced(this, 4));
        MaterialButton toggle = new MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        toggle.setIconResource(R.drawable.ic_pause);
        toggle.setIconSize(MaterialUi.dp(this, 22));
        toggle.setIconPadding(MaterialUi.dp(this, 8));
        toggle.setIconGravity(com.google.android.material.button.MaterialButton
                .ICON_GRAVITY_TEXT_START);
        toggle.setGravity(android.view.Gravity.CENTER);
        toggle.setText(R.string.review_preview_pause);
        toggle.setAllCaps(false);
        toggle.setSingleLine(true);
        toggle.setCornerRadius(MaterialUi.dp(this, 999));
        controls.addView(toggle, new LinearLayout.LayoutParams(
                MaterialUi.dp(this, 160), MaterialUi.dp(this, 52)));
        toggle.setOnClickListener(v -> {
            if (player.isPlaying()) {
                player.pause();
                toggle.setIconResource(R.drawable.ic_play);
                toggle.setText(R.string.review_preview_play);
            } else {
                player.start();
                toggle.setIconResource(R.drawable.ic_pause);
                toggle.setText(R.string.review_preview_pause);
            }
        });
        androidx.appcompat.app.AlertDialog mini = MaterialUi.dialog(this)
                .setTitle(R.string.play_here).setView(content)
                .setNegativeButton(R.string.close, null).create();
        mini.setOnDismissListener(d -> player.stopPlayback());
        mini.show();
        player.setVideoURI(Uri.parse(clip.id()));
        player.setOnPreparedListener(media -> {
            // Aspect-fit inside the stage, centered both ways: a
            // portrait clip sits in the middle, never hugging the
            // start edge with empty space beside it.
            int videoWidth = media.getVideoWidth();
            int videoHeight = media.getVideoHeight();
            int maxWidth = stage.getWidth() > 0 ? stage.getWidth()
                    : getResources().getDisplayMetrics().widthPixels - inset * 2;
            if (videoWidth > 0 && videoHeight > 0 && maxWidth > 0) {
                float scale = Math.min((float) maxWidth / videoWidth,
                        (float) stageHeight / videoHeight);
                android.widget.FrameLayout.LayoutParams params =
                        new android.widget.FrameLayout.LayoutParams(
                                Math.round(videoWidth * scale),
                                Math.round(videoHeight * scale),
                                android.view.Gravity.CENTER);
                player.setLayoutParams(params);
            }
            player.start();
        });
    }
    private void play(String id) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(id), "video/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException e) { status.setText(R.string.no_player); }
        catch (SecurityException e) { status.setText(R.string.video_unavailable); }
    }
    @Override protected void onDestroy() { generation++; thumbnailGeneration++; worker.shutdownNow(); thumbnails.shutdownNow(); super.onDestroy(); }
}
