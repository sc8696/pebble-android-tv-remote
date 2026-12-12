// Pebble Android TV remote: the watch app, for Pebble Time 2.
// Touch box: swipe up/down/left/right moves the TV's focus, tap presses OK.
// Buttons: UP/DOWN = volume, SELECT = Home, BACK = Back. Holding BACK closes the app (PebbleOS does that).
// The phone app (com.pebbletvremote) gets each command and sends it to the TV.

#include <pebble.h>

#define MAX_TVS 16
#define NAMES_SIZE 1024
#define SWIPE_MIN 25      // pixels a finger must move for a swipe, less is a tap
#define QUEUE_SIZE 8
#define RETRY_MS 4000
#define FEEDBACK_MS 350
#define VOLUME_REPEAT_MS 150
#define BOX_RADIUS 16
#define HIGHLIGHT_COLOR GColorVividCerulean

typedef enum {
  CMD_UP, CMD_RIGHT, CMD_DOWN, CMD_LEFT, CMD_OK,
  CMD_VOL_UP, CMD_VOL_DOWN, CMD_HOME, CMD_BACK,
  CMD_LIST, CMD_SELECT,
} Cmd;
static const char *CMD_NAMES[] = {
  "up", "right", "down", "left", "ok",
  "volup", "voldown", "home", "back",
  "list", "select",
};
static const char *CMD_LABELS[] = { [CMD_VOL_UP] = "Vol +", [CMD_VOL_DOWN] = "Vol -", [CMD_HOME] = "Home", [CMD_BACK] = "Back" };

static Window *s_loading_window, *s_menu_window, *s_remote_window;
static TextLayer *s_loading_text, *s_name_text, *s_status_text;
static MenuLayer *s_menu;
static Layer *s_box;

static char s_names_buf[NAMES_SIZE];
static char *s_names[MAX_TVS];
static int s_count = -1;  // -1 until the phone sends the TV list
static int s_tv;
static char s_status[64];

static int s_active = -1;  // command to show feedback for, -1 = none
static AppTimer *s_feedback_timer;

static uint8_t s_queue[QUEUE_SIZE];
static int s_q_head, s_q_len;
static bool s_sending;

static bool s_touching;
static int16_t s_x0, s_y0, s_x, s_y;

static const uint32_t TICK[] = { 25 };

// ------------------------------------------------------------------ messages

static void set_status(const char *text) {
  strncpy(s_status, text, sizeof(s_status) - 1);
  if (s_status_text) text_layer_set_text(s_status_text, s_status);
}

static void send_next(void) {
  if (s_sending || s_q_len == 0) return;
  DictionaryIterator *it;
  if (app_message_outbox_begin(&it) != APP_MSG_OK) return;
  dict_write_cstring(it, MESSAGE_KEY_cmd, CMD_NAMES[s_queue[s_q_head]]);
  dict_write_int32(it, MESSAGE_KEY_tv, s_tv);
  if (app_message_outbox_send() != APP_MSG_OK) return;
  s_sending = true;
  s_q_head = (s_q_head + 1) % QUEUE_SIZE;
  s_q_len--;
}

static void queue_cmd(Cmd cmd) {
  if (s_q_len < QUEUE_SIZE) {
    s_queue[(s_q_head + s_q_len) % QUEUE_SIZE] = cmd;
    s_q_len++;
  }
  send_next();
}

static void outbox_sent(DictionaryIterator *it, void *ctx) {
  s_sending = false;
  send_next();
}

static void outbox_failed(DictionaryIterator *it, AppMessageResult reason, void *ctx) {
  s_sending = false;
  set_status("Phone not reachable");
  send_next();
}

static void got_tv_list(int count, const char *names) {
  strncpy(s_names_buf, names, NAMES_SIZE - 1);
  s_count = 0;
  char *p = s_names_buf;
  while (s_count < count && s_count < MAX_TVS && *p) {
    s_names[s_count++] = p;
    char *nl = strchr(p, '\n');
    if (!nl) break;
    *nl = '\0';
    p = nl + 1;
  }

  if (s_count == 0) {
    if (s_loading_text) text_layer_set_text(s_loading_text, "No TVs yet.\n\nAdd one in the Pebble Android TV remote phone app.");
    return;
  }
  // One TV: go straight to the remote. More: let the user pick.
  window_stack_push(s_count == 1 ? s_remote_window : s_menu_window, true);
  window_stack_remove(s_loading_window, false);
}

static void inbox_received(DictionaryIterator *it, void *ctx) {
  Tuple *count = dict_find(it, MESSAGE_KEY_count);
  if (count && s_count < 0) {
    Tuple *names = dict_find(it, MESSAGE_KEY_names);
    got_tv_list(count->value->int32, names ? names->value->cstring : "");
  }
  Tuple *status = dict_find(it, MESSAGE_KEY_status);
  if (status) set_status(status->value->cstring);
}

static void retry_cb(void *ctx) {
  if (s_count >= 0) return;
  if (s_loading_text) text_layer_set_text(s_loading_text, "No reply from phone.\n\nIs the Pebble Android TV remote phone app installed?");
  if (s_q_len == 0) queue_cmd(CMD_LIST);
  else send_next();
  app_timer_register(RETRY_MS, retry_cb, NULL);
}

// ------------------------------------------------------------------ remote window

static void redraw_box(void) {
  if (s_box) layer_mark_dirty(s_box);
}

static void feedback_clear(void *ctx) {
  s_feedback_timer = NULL;
  s_active = -1;
  redraw_box();
}

static void press(Cmd cmd) {
  queue_cmd(cmd);
  s_active = cmd;
  redraw_box();
  if (s_feedback_timer) app_timer_reschedule(s_feedback_timer, FEEDBACK_MS);
  else s_feedback_timer = app_timer_register(FEEDBACK_MS, feedback_clear, NULL);
}

static int iabs(int v) { return v < 0 ? -v : v; }

static void gesture(int dx, int dy) {
  if (iabs(dx) < SWIPE_MIN && iabs(dy) < SWIPE_MIN) press(CMD_OK);
  else if (iabs(dx) > iabs(dy)) press(dx > 0 ? CMD_RIGHT : CMD_LEFT);
  else press(dy > 0 ? CMD_DOWN : CMD_UP);
  vibes_enqueue_custom_pattern((VibePattern) { .durations = TICK, .num_segments = 1 });
}

static void touch_handler(const TouchEvent *e, void *ctx) {
  switch (e->type) {
    case TouchEvent_Touchdown:
      s_touching = true;
      s_x0 = s_x = e->x;
      s_y0 = s_y = e->y;
      break;
    case TouchEvent_PositionUpdate:
      s_x = e->x;
      s_y = e->y;
      break;
    case TouchEvent_Liftoff:
      if (s_touching) gesture(s_x - s_x0, s_y - s_y0);
      s_touching = false;
      break;
  }
  redraw_box();
}

static void box_update(Layer *layer, GContext *ctx) {
  GRect b = layer_get_bounds(layer);
  graphics_context_set_fill_color(ctx, GColorDarkGray);
  graphics_fill_rect(ctx, b, BOX_RADIUS, GCornersAll);

  // Swipes light up a bar along that edge, a tap lights up the whole border.
  graphics_context_set_fill_color(ctx, HIGHLIGHT_COLOR);
  const int16_t w = b.size.w, h = b.size.h, len = BOX_RADIUS;
  switch (s_active) {
    case CMD_UP: graphics_fill_rect(ctx, GRect(len, 4, w - 2 * len, 6), 3, GCornersAll); break;
    case CMD_DOWN: graphics_fill_rect(ctx, GRect(len, h - 10, w - 2 * len, 6), 3, GCornersAll); break;
    case CMD_LEFT: graphics_fill_rect(ctx, GRect(4, len, 6, h - 2 * len), 3, GCornersAll); break;
    case CMD_RIGHT: graphics_fill_rect(ctx, GRect(w - 10, len, 6, h - 2 * len), 3, GCornersAll); break;
    case CMD_OK:
      graphics_context_set_stroke_color(ctx, HIGHLIGHT_COLOR);
      graphics_context_set_stroke_width(ctx, 3);
      graphics_draw_round_rect(ctx, grect_inset(b, GEdgeInsets(2)), BOX_RADIUS - 2);
      break;
    case CMD_VOL_UP: case CMD_VOL_DOWN: case CMD_HOME: case CMD_BACK:
      graphics_context_set_text_color(ctx, GColorWhite);
      graphics_draw_text(ctx, CMD_LABELS[s_active], fonts_get_system_font(FONT_KEY_GOTHIC_28_BOLD),
                         GRect(0, h / 2 - 22, w, 34), GTextOverflowModeTrailingEllipsis, GTextAlignmentCenter, NULL);
      break;
  }

  if (s_touching) {
    GRect f = layer_get_frame(layer);
    graphics_context_set_fill_color(ctx, GColorLightGray);
    graphics_fill_circle(ctx, GPoint(s_x - f.origin.x, s_y - f.origin.y), 12);
  }
}

static void vol_up_click(ClickRecognizerRef r, void *ctx) { press(CMD_VOL_UP); }
static void vol_down_click(ClickRecognizerRef r, void *ctx) { press(CMD_VOL_DOWN); }
static void home_click(ClickRecognizerRef r, void *ctx) { press(CMD_HOME); }
static void back_click(ClickRecognizerRef r, void *ctx) { press(CMD_BACK); }

static void remote_click_config(void *ctx) {
  window_single_repeating_click_subscribe(BUTTON_ID_UP, VOLUME_REPEAT_MS, vol_up_click);
  window_single_repeating_click_subscribe(BUTTON_ID_DOWN, VOLUME_REPEAT_MS, vol_down_click);
  window_single_click_subscribe(BUTTON_ID_SELECT, home_click);
  // A plain click handler fires on button down, so holding BACK to quit would also send Back to the TV.
  // A 1-click multi-click fires on release instead, and a hold that quits the app never gets released here.
  window_multi_click_subscribe(BUTTON_ID_BACK, 1, 1, 0, false, back_click);
}

static TextLayer *make_text(Layer *parent, GRect frame, const char *font, GColor color) {
  TextLayer *t = text_layer_create(frame);
  text_layer_set_font(t, fonts_get_system_font(font));
  text_layer_set_text_alignment(t, GTextAlignmentCenter);
  text_layer_set_background_color(t, GColorClear);
  text_layer_set_text_color(t, color);
  layer_add_child(parent, text_layer_get_layer(t));
  return t;
}

static void remote_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  GRect b = layer_get_bounds(root);
  s_name_text = make_text(root, GRect(4, 2, b.size.w - 8, 32), FONT_KEY_GOTHIC_24_BOLD, GColorWhite);
  s_box = layer_create(GRect(6, 38, b.size.w - 12, b.size.h - 44));
  layer_set_update_proc(s_box, box_update);
  layer_add_child(root, s_box);
  GRect box = layer_get_bounds(s_box);
  s_status_text = make_text(s_box, GRect(8, box.size.h - 50, box.size.w - 16, 44), FONT_KEY_GOTHIC_18, GColorLightGray);
}

static void remote_unload(Window *w) {
  text_layer_destroy(s_name_text);
  text_layer_destroy(s_status_text);
  layer_destroy(s_box);
  s_name_text = s_status_text = NULL;
  s_box = NULL;
}

static void remote_appear(Window *w) {
  text_layer_set_text(s_name_text, s_names[s_tv]);
  if (touch_service_is_enabled()) {
    set_status("Connecting...");
    touch_service_subscribe(touch_handler, NULL);
  } else {
    set_status("Touch screen not available");
  }
  queue_cmd(CMD_SELECT);
}

static void remote_disappear(Window *w) {
  touch_service_unsubscribe();
  s_touching = false;
}

// ------------------------------------------------------------------ TV picker

static uint16_t menu_rows(MenuLayer *m, uint16_t section, void *ctx) {
  return s_count;
}

static int16_t menu_header_height(MenuLayer *m, uint16_t section, void *ctx) {
  return MENU_CELL_BASIC_HEADER_HEIGHT;
}

static void menu_draw_header(GContext *ctx, const Layer *cell, uint16_t section, void *data) {
  menu_cell_basic_header_draw(ctx, cell, "Choose a TV");
}

static void menu_draw_row(GContext *ctx, const Layer *cell, MenuIndex *idx, void *data) {
  menu_cell_basic_draw(ctx, cell, s_names[idx->row], NULL, NULL);
}

static void menu_select(MenuLayer *m, MenuIndex *idx, void *ctx) {
  s_tv = idx->row;
  window_stack_push(s_remote_window, true);
}

static void menu_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  s_menu = menu_layer_create(layer_get_bounds(root));
  menu_layer_set_callbacks(s_menu, NULL, (MenuLayerCallbacks) {
    .get_num_rows = menu_rows,
    .get_header_height = menu_header_height,
    .draw_header = menu_draw_header,
    .draw_row = menu_draw_row,
    .select_click = menu_select,
  });
  menu_layer_set_normal_colors(s_menu, GColorBlack, GColorWhite);
  menu_layer_set_highlight_colors(s_menu, HIGHLIGHT_COLOR, GColorBlack);
  menu_layer_set_click_config_onto_window(s_menu, w);
  layer_add_child(root, menu_layer_get_layer(s_menu));
}

static void menu_unload(Window *w) {
  menu_layer_destroy(s_menu);
  s_menu = NULL;
}

// ------------------------------------------------------------------ loading window

static void loading_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  GRect b = layer_get_bounds(root);
  s_loading_text = make_text(root, GRect(10, 50, b.size.w - 20, b.size.h - 60), FONT_KEY_GOTHIC_24_BOLD, GColorWhite);
  text_layer_set_text(s_loading_text, "Asking phone for TVs...");
}

static void loading_unload(Window *w) {
  text_layer_destroy(s_loading_text);
  s_loading_text = NULL;
}

// ------------------------------------------------------------------ app

static Window *make_window(WindowHandlers handlers) {
  Window *w = window_create();
  window_set_background_color(w, GColorBlack);
  window_set_window_handlers(w, handlers);
  return w;
}

static void init(void) {
  s_loading_window = make_window((WindowHandlers) { .load = loading_load, .unload = loading_unload });
  s_menu_window = make_window((WindowHandlers) { .load = menu_load, .unload = menu_unload });
  s_remote_window = make_window((WindowHandlers) {
    .load = remote_load,
    .unload = remote_unload,
    .appear = remote_appear,
    .disappear = remote_disappear,
  });
  window_set_click_config_provider(s_remote_window, remote_click_config);

  app_message_register_inbox_received(inbox_received);
  app_message_register_outbox_sent(outbox_sent);
  app_message_register_outbox_failed(outbox_failed);
  app_message_open(NAMES_SIZE + 64, 64);

  window_stack_push(s_loading_window, true);
  queue_cmd(CMD_LIST);
  app_timer_register(RETRY_MS, retry_cb, NULL);
}

static void deinit(void) {
  window_destroy(s_remote_window);
  window_destroy(s_menu_window);
  window_destroy(s_loading_window);
}

int main(void) {
  init();
  app_event_loop();
  deinit();
}
