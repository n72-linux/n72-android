/*
 * sense35_gles_preview.c - Pure OpenGL ES 1.1 Sense 3.5 renderer on n72-gles
 *
 * Exercises PowerVR MBX Lite GLES 1.1 (textures, alpha blending, frustum
 * perspective, 3D carousel transforms) and writes 320x480 PPM previews:
 *   sense35_home.ppm, sense35_carousel.ppm, sense35_lockscreen.ppm
 */

#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <EGL/egl.h>
#include <GLES/gl.h>
#include <n72egl.h>

#define SCR_W 320
#define SCR_H 480
#define TEX_W 512
#define TEX_H 512

typedef struct {
	uint8_t px[TEX_H][TEX_W][4];
} texbuf_t;

static inline uint8_t clamp8(int v)
{
	return (uint8_t)(v < 0 ? 0 : (v > 255 ? 255 : v));
}

static void blend_px(texbuf_t *tb, int x, int y, uint8_t r, uint8_t g, uint8_t b, uint8_t a)
{
	if (x < 0 || x >= SCR_W || y < 0 || y >= SCR_H || a == 0)
		return;
	uint8_t *dst = tb->px[y][x];
	if (a == 255) {
		dst[0] = r; dst[1] = g; dst[2] = b; dst[3] = 255;
		return;
	}
	int inv = 255 - a;
	dst[0] = (uint8_t)((dst[0] * inv + r * a) / 255);
	dst[1] = (uint8_t)((dst[1] * inv + g * a) / 255);
	dst[2] = (uint8_t)((dst[2] * inv + b * a) / 255);
	dst[3] = 255;
}

static void fill_round_rect(texbuf_t *tb, float x0, float y0, float x1, float y1,
			    float rad, uint8_t r_top, uint8_t g_top, uint8_t b_top,
			    uint8_t r_bot, uint8_t g_bot, uint8_t b_bot, uint8_t a)
{
	int ix0 = (int)floorf(x0), iy0 = (int)floorf(y0);
	int ix1 = (int)ceilf(x1), iy1 = (int)ceilf(y1);
	if (ix0 < 0) ix0 = 0;
	if (iy0 < 0) iy0 = 0;
	if (ix1 > SCR_W) ix1 = SCR_W;
	if (iy1 > SCR_H) iy1 = SCR_H;

	float h = (y1 - y0) > 1.f ? (y1 - y0) : 1.f;
	for (int y = iy0; y < iy1; y++) {
		float t = (y - y0) / h;
		if (t < 0.f) t = 0.f;
		if (t > 1.f) t = 1.f;
		uint8_t cr = (uint8_t)(r_top + (r_bot - r_top) * t);
		uint8_t cg = (uint8_t)(g_top + (g_bot - g_top) * t);
		uint8_t cb = (uint8_t)(b_top + (b_bot - b_top) * t);
		for (int x = ix0; x < ix1; x++) {
			float cx = (x < x0 + rad) ? (x0 + rad) : ((x > x1 - rad) ? (x1 - rad) : (float)x);
			float cy = (y < y0 + rad) ? (y0 + rad) : ((y > y1 - rad) ? (y1 - rad) : (float)y);
			float dx = x - cx, dy = y - cy;
			if (dx * dx + dy * dy <= rad * rad)
				blend_px(tb, x, y, cr, cg, cb, a);
		}
	}
}

static void draw_circle_grad(texbuf_t *tb, float cx, float cy, float rad,
			     uint8_t r0, uint8_t g0, uint8_t b0, uint8_t a0,
			     uint8_t r1, uint8_t g1, uint8_t b1, uint8_t a1)
{
	int ix0 = (int)floorf(cx - rad), iy0 = (int)floorf(cy - rad);
	int ix1 = (int)ceilf(cx + rad), iy1 = (int)ceilf(cy + rad);
	for (int y = iy0; y <= iy1; y++) {
		for (int x = ix0; x <= ix1; x++) {
			float d = sqrtf((x - cx) * (x - cx) + (y - cy) * (y - cy));
			if (d <= rad) {
				float t = d / rad;
				blend_px(tb, x, y,
					 (uint8_t)(r0 + (r1 - r0) * t),
					 (uint8_t)(g0 + (g1 - g0) * t),
					 (uint8_t)(b0 + (b1 - b0) * t),
					 (uint8_t)(a0 + (a1 - a0) * t));
			}
		}
	}
}

static void draw_ring(texbuf_t *tb, float cx, float cy, float r_in, float r_out,
		      uint8_t r, uint8_t g, uint8_t b, uint8_t a)
{
	int ix0 = (int)floorf(cx - r_out), iy0 = (int)floorf(cy - r_out);
	int ix1 = (int)ceilf(cx + r_out), iy1 = (int)ceilf(cy + r_out);
	for (int y = iy0; y <= iy1; y++) {
		for (int x = ix0; x <= ix1; x++) {
			float d = sqrtf((x - cx) * (x - cx) + (y - cy) * (y - cy));
			if (d >= r_in && d <= r_out) {
				float shade = 1.0f - 0.35f * ((y - (cy - r_out)) / (2.f * r_out));
				blend_px(tb, x, y,
					 clamp8((int)(r * shade)),
					 clamp8((int)(g * shade)),
					 clamp8((int)(b * shade)), a);
			}
		}
	}
}

/* Crisp 7-segment-style bold rounded digit renderer for the Flip Clock */
static void draw_digit(texbuf_t *tb, int d, float x, float y, float w, float h)
{
	static const uint8_t segs[10] = {
		0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F
	};
	if (d < 0 || d > 9) return;
	uint8_t m = segs[d];
	float t = w * 0.22f;
	float r = t * 0.45f;
	float hm = h * 0.5f;
	if (m & 0x01) fill_round_rect(tb, x, y, x + w, y + t, r, 22, 26, 32, 22, 26, 32, 255);
	if (m & 0x02) fill_round_rect(tb, x + w - t, y, x + w, y + hm + t * 0.3f, r, 22, 26, 32, 22, 26, 32, 255);
	if (m & 0x04) fill_round_rect(tb, x + w - t, y + hm - t * 0.3f, x + w, y + h, r, 22, 26, 32, 22, 26, 32, 255);
	if (m & 0x08) fill_round_rect(tb, x, y + h - t, x + w, y + h, r, 22, 26, 32, 22, 26, 32, 255);
	if (m & 0x10) fill_round_rect(tb, x, y + hm - t * 0.3f, x + t, y + h, r, 22, 26, 32, 22, 26, 32, 255);
	if (m & 0x20) fill_round_rect(tb, x, y, x + t, y + hm + t * 0.3f, r, 22, 26, 32, 22, 26, 32, 255);
	if (m & 0x40) fill_round_rect(tb, x, y + hm - t * 0.5f, x + w, y + hm + t * 0.5f, r, 22, 26, 32, 22, 26, 32, 255);
}

static void draw_bokeh_bg(texbuf_t *tb)
{
	memset(tb, 0, sizeof(*tb));
	for (int y = 0; y < SCR_H; y++) {
		float vy = y / (float)SCR_H;
		for (int x = 0; x < SCR_W; x++) {
			float vx = x / (float)SCR_W;
			float r = 20 + 205 * powf(vx, 1.5f) * (0.4f + 0.6f * sinf(vy * 3.0f));
			float g = 55 + 150 * sinf(vy * 2.6f) * (1.0f - 0.35f * vx);
			float b = 180 * (1.0f - 0.7f * vx) + 60 * vy;
			tb->px[y][x][0] = clamp8((int)r);
			tb->px[y][x][1] = clamp8((int)g);
			tb->px[y][x][2] = clamp8((int)b);
			tb->px[y][x][3] = 255;
		}
	}
	draw_circle_grad(tb, 230, 110, 95, 255, 255, 255, 65, 255, 255, 255, 0);
	draw_circle_grad(tb, 85, 190, 80, 130, 220, 255, 55, 130, 220, 255, 0);
	draw_circle_grad(tb, 250, 280, 110, 255, 200, 110, 65, 255, 200, 110, 0);
	draw_circle_grad(tb, 70, 340, 90, 90, 150, 255, 50, 90, 150, 255, 0);
}

static void draw_status_bar(texbuf_t *tb)
{
	fill_round_rect(tb, 0, 0, SCR_W, 20, 0, 48, 54, 62, 14, 16, 20, 240);
	/* Battery & Wi-Fi indicator pills */
	fill_round_rect(tb, 252, 5, 272, 15, 2, 120, 210, 30, 70, 140, 10, 255);
	fill_round_rect(tb, 232, 10, 236, 15, 1, 220, 230, 240, 220, 230, 240, 255);
	fill_round_rect(tb, 238, 7, 242, 15, 1, 220, 230, 240, 220, 230, 240, 255);
	fill_round_rect(tb, 244, 4, 248, 15, 1, 220, 230, 240, 220, 230, 240, 255);
}

static void draw_flip_clock_and_weather(texbuf_t *tb, float top_y)
{
	/* Dark translucent weather bar below flip cards */
	fill_round_rect(tb, 14, top_y + 100, 306, top_y + 154, 8, 28, 34, 44, 12, 15, 20, 215);

	/* Left & Right Flip Cards */
	float cw = 140, ch = 104, r = 9;
	float lx = 14, rx = 166;
	fill_round_rect(tb, lx - 1, top_y + 2, lx + cw + 1, top_y + ch + 4, r, 0, 0, 0, 0, 0, 0, 110);
	fill_round_rect(tb, rx - 1, top_y + 2, rx + cw + 1, top_y + ch + 4, r, 0, 0, 0, 0, 0, 0, 110);

	fill_round_rect(tb, lx, top_y, lx + cw, top_y + ch * 0.5f, r, 255, 255, 255, 242, 244, 248, 255);
	fill_round_rect(tb, lx, top_y + ch * 0.5f, lx + cw, top_y + ch, r, 222, 226, 232, 198, 204, 212, 255);

	fill_round_rect(tb, rx, top_y, rx + cw, top_y + ch * 0.5f, r, 255, 255, 255, 242, 244, 248, 255);
	fill_round_rect(tb, rx, top_y + ch * 0.5f, rx + cw, top_y + ch, r, 222, 226, 232, 198, 204, 212, 255);

	/* Digits: 5 and 39 */
	draw_digit(tb, 5, lx + 44, top_y + 14, 52, 76);
	draw_digit(tb, 3, rx + 20, top_y + 14, 44, 76);
	draw_digit(tb, 9, rx + 76, top_y + 14, 44, 76);

	/* Center split-flap hinge */
	fill_round_rect(tb, lx + 2, top_y + ch * 0.5f - 1, lx + cw - 2, top_y + ch * 0.5f + 1, 0, 90, 96, 105, 90, 96, 105, 190);
	fill_round_rect(tb, rx + 2, top_y + ch * 0.5f - 1, rx + cw - 2, top_y + ch * 0.5f + 1, 0, 90, 96, 105, 90, 96, 105, 190);

	/* Signature overlapping fluffy 3D cloud */
	float cy = top_y + ch + 4;
	draw_circle_grad(tb, 160, cy + 12, 34, 0, 0, 0, 110, 0, 0, 0, 0);
	draw_circle_grad(tb, 142, cy + 2, 16, 255, 255, 255, 255, 190, 200, 212, 255);
	draw_circle_grad(tb, 178, cy + 3, 15, 255, 255, 255, 255, 190, 200, 212, 255);
	draw_circle_grad(tb, 154, cy - 7, 19, 255, 255, 255, 255, 205, 214, 224, 255);
	draw_circle_grad(tb, 170, cy - 4, 16, 255, 255, 255, 255, 200, 208, 220, 255);
	draw_circle_grad(tb, 160, cy + 5, 18, 255, 255, 255, 255, 185, 196, 208, 255);
}

static void draw_rosie_dock(texbuf_t *tb)
{
	/* Curved metallic dock */
	for (int x = 0; x < SCR_W; x++) {
		float u = (x - SCR_W * 0.5f) / (SCR_W * 0.5f);
		float top_y = 414.f + 18.f * u * u;
		for (int y = (int)top_y; y < SCR_H; y++) {
			float t = (y - top_y) / (SCR_H - top_y);
			uint8_t c = clamp8((int)(78 - t * 56));
			blend_px(tb, x, y, c, (uint8_t)(c + 4), (uint8_t)(c + 12), 255);
		}
		blend_px(tb, x, (int)top_y, 200, 210, 222, 200);
	}
	/* Left Apps circle, Center Music pill, Right + circle */
	draw_circle_grad(tb, 44, 448, 20, 78, 86, 98, 255, 32, 36, 42, 255);
	draw_ring(tb, 44, 448, 18.5f, 20.5f, 220, 230, 240, 180);
	draw_circle_grad(tb, 276, 448, 20, 78, 86, 98, 255, 32, 36, 42, 255);
	draw_ring(tb, 276, 448, 18.5f, 20.5f, 220, 230, 240, 180);
	fill_round_rect(tb, 88, 428, 232, 468, 14, 90, 98, 110, 28, 32, 38, 255);
	fill_round_rect(tb, 90, 429, 230, 431, 1, 220, 230, 240, 180, 190, 200, 110);
}

static void build_home_texture(texbuf_t *tb)
{
	static const uint8_t cols[8][3] = {
		{ 125, 210, 26 }, { 242, 182, 56 }, { 80, 90, 102 }, { 86, 176, 244 },
		{ 66, 184, 240 }, { 140, 92, 230 }, { 102, 184, 112 }, { 123, 133, 146 }
	};
	draw_bokeh_bg(tb);
	draw_status_bar(tb);
	draw_flip_clock_and_weather(tb, 28);

	/* 4x2 Sense icon grid + dark pill labels */
	for (int r = 0; r < 2; r++) {
		for (int c = 0; c < 4; c++) {
			int idx = r * 4 + c;
			float ix = 20 + c * 74;
			float iy = 212 + r * 92;
			fill_round_rect(tb, ix, iy + 3, ix + 52, iy + 55, 11, 0, 0, 0, 0, 0, 0, 110);
			fill_round_rect(tb, ix, iy, ix + 52, iy + 52, 11,
					cols[idx][0], cols[idx][1], cols[idx][2],
					cols[idx][0] / 2, cols[idx][1] / 2, cols[idx][2] / 2, 255);
			fill_round_rect(tb, ix + 4, iy + 3, ix + 48, iy + 24, 8, 255, 255, 255, 255, 255, 255, 70);
			fill_round_rect(tb, ix - 4, iy + 58, ix + 56, iy + 72, 6, 0, 0, 0, 0, 0, 0, 160);
		}
	}
	draw_rosie_dock(tb);
}

static void build_lockscreen_texture(texbuf_t *tb)
{
	draw_bokeh_bg(tb);
	draw_status_bar(tb);
	draw_flip_clock_and_weather(tb, 34);

	/* Bottom curved lock tray */
	for (int x = 0; x < SCR_W; x++) {
		float u = (x - SCR_W * 0.5f) / (SCR_W * 0.5f);
		float top_y = 368.f + 22.f * u * u;
		for (int y = (int)top_y; y < SCR_H; y++)
			blend_px(tb, x, y, 22, 26, 34, 215);
	}

	/* 4 Shortcut Orbs */
	static const uint8_t sc[4][3] = {
		{ 125, 210, 26 }, { 242, 182, 56 }, { 66, 184, 240 }, { 136, 146, 160 }
	};
	float sx[4] = { 52, 123, 197, 268 };
	float sy[4] = { 346, 330, 330, 346 };
	for (int i = 0; i < 4; i++) {
		draw_circle_grad(tb, sx[i], sy[i], 20, sc[i][0], sc[i][1], sc[i][2], 255, 26, 32, 40, 255);
		draw_ring(tb, sx[i], sy[i], 19, 20.5f, 235, 242, 250, 190);
	}

	/* Iconic Sense 3.5 Metallic Drag Ring */
	draw_circle_grad(tb, 160, 442, 62, 140, 220, 24, 95, 140, 220, 24, 0);
	draw_circle_grad(tb, 160, 442, 40, 0, 0, 0, 110, 0, 0, 0, 80);
	draw_ring(tb, 160, 442, 36, 46, 240, 245, 250, 255);
	draw_ring(tb, 160, 442, 45, 47, 255, 255, 255, 210);
}

static void render_fullscreen_tex(GLuint tex)
{
	static const GLfloat v[] = { -1, -1, 0,  1, -1, 0,  -1, 1, 0,  1, 1, 0 };
	static const GLfloat uv[] = {
		0.f, (float)SCR_H / TEX_H,
		(float)SCR_W / TEX_W, (float)SCR_H / TEX_H,
		0.f, 0.f,
		(float)SCR_W / TEX_W, 0.f,
	};
	glDisable(GL_DEPTH_TEST);
	glMatrixMode(GL_PROJECTION);
	glLoadIdentity();
	glOrthof(-1.f, 1.f, -1.f, 1.f, -1.f, 1.f);
	glMatrixMode(GL_MODELVIEW);
	glLoadIdentity();
	glColor4f(1.f, 1.f, 1.f, 1.f);
	glBindTexture(GL_TEXTURE_2D, tex);
	glVertexPointer(3, GL_FLOAT, 0, v);
	glTexCoordPointer(2, GL_FLOAT, 0, uv);
	glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

static void render_carousel_frame(GLuint tex_bg, GLuint tex_panel)
{
	static const GLfloat card_v[] = {
		-0.55f, -0.82f, 0.f,  0.55f, -0.82f, 0.f,
		-0.55f,  0.82f, 0.f,  0.55f,  0.82f, 0.f
	};
	static const GLfloat card_uv[] = {
		0.f, (float)SCR_H / TEX_H,
		(float)SCR_W / TEX_W, (float)SCR_H / TEX_H,
		0.f, 0.f,
		(float)SCR_W / TEX_W, 0.f,
	};

	glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
	render_fullscreen_tex(tex_bg);

	/* Dark dim scrim */
	glDisable(GL_TEXTURE_2D);
	glColor4f(0.03f, 0.04f, 0.07f, 0.45f);
	static const GLfloat scrim_v[] = { -1, -1, 0,  1, -1, 0,  -1, 1, 0,  1, 1, 0 };
	glVertexPointer(3, GL_FLOAT, 0, scrim_v);
	glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
	glEnable(GL_TEXTURE_2D);

	/* 3D Perspective Carousel */
	glEnable(GL_DEPTH_TEST);
	glMatrixMode(GL_PROJECTION);
	glLoadIdentity();
	float aspect = (float)SCR_W / SCR_H;
	float nr = 0.5f, top = nr * tanf(23.f * (float)M_PI / 180.f);
	glFrustumf(-top * aspect, top * aspect, -top, top, nr, 20.f);
	glMatrixMode(GL_MODELVIEW);

	glBindTexture(GL_TEXTURE_2D, tex_panel);
	glVertexPointer(3, GL_FLOAT, 0, card_v);
	glTexCoordPointer(2, GL_FLOAT, 0, card_uv);

	float angle_deg = 24.f;
	float radius = 1.55f;
	for (int i = 0; i < 5; i++) {
		float theta = i * 72.f - angle_deg;
		float rad = theta * (float)M_PI / 180.f;
		float x = sinf(rad) * radius;
		float z = cosf(rad) * radius - 3.65f;
		float fade = 0.55f + 0.45f * fmaxf(0.f, cosf(rad));

		glLoadIdentity();
		glTranslatef(x, 0.04f, z);
		glRotatef(theta * 0.85f, 0.f, 1.f, 0.f);
		glColor4f(fade, fade, fade, 0.96f);
		glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
	}
}

static void save_frame(const char *dir, const char *name)
{
	char path[512];
	snprintf(path, sizeof(path), "%s/%s", dir, name);
	if (present_write_ppm(path, n72_egl_current_target()) != 0) {
		fprintf(stderr, "present_write_ppm failed for %s\n", path);
		exit(1);
	}
	printf("wrote %s\n", path);
}

int main(int argc, char **argv)
{
	const char *out_dir = (argc > 1) ? argv[1] : ".";
	EGLDisplay dpy;
	EGLConfig cfg;
	EGLContext ctx;
	EGLSurface surf;
	EGLint n, attribs[] = { EGL_RED_SIZE, 8, EGL_DEPTH_SIZE, 16, EGL_NONE };
	struct n72_native_window win = { SCR_W, SCR_H, 0 };
	static texbuf_t tex_bg, tex_home, tex_lock;
	GLuint tids[3];

	dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
	if (!eglInitialize(dpy, NULL, NULL) || !eglChooseConfig(dpy, attribs, &cfg, 1, &n) || n < 1) {
		fprintf(stderr, "EGL init failed\n");
		return 1;
	}
	ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, NULL);
	surf = eglCreateWindowSurface(dpy, cfg, &win, NULL);
	if (ctx == EGL_NO_CONTEXT || surf == EGL_NO_SURFACE || !eglMakeCurrent(dpy, surf, surf, ctx)) {
		fprintf(stderr, "EGL surface/context failed\n");
		return 1;
	}

	glViewport(0, 0, SCR_W, SCR_H);
	glEnable(GL_TEXTURE_2D);
	glEnable(GL_BLEND);
	glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
	glEnableClientState(GL_VERTEX_ARRAY);
	glEnableClientState(GL_TEXTURE_COORD_ARRAY);

	draw_bokeh_bg(&tex_bg);
	build_home_texture(&tex_home);
	build_lockscreen_texture(&tex_lock);

	glGenTextures(3, tids);
	texbuf_t *src[3] = { &tex_bg, &tex_home, &tex_lock };
	for (int i = 0; i < 3; i++) {
		glBindTexture(GL_TEXTURE_2D, tids[i]);
		glTexParameterx(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
		glTexParameterx(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
		glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, TEX_W, TEX_H, 0,
			     GL_RGBA, GL_UNSIGNED_BYTE, src[i]->px);
	}

	/* 1. Sense 3.5 Home Screen */
	glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
	render_fullscreen_tex(tids[1]);
	glFinish();
	save_frame(out_dir, "sense35_home.ppm");

	/* 2. Sense 3.5 3D Spinning Carousel */
	render_carousel_frame(tids[0], tids[1]);
	glFinish();
	save_frame(out_dir, "sense35_carousel.ppm");

	/* 3. Sense 3.5 Drag-Ring Lockscreen */
	glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
	render_fullscreen_tex(tids[2]);
	glFinish();
	save_frame(out_dir, "sense35_lockscreen.ppm");

	eglDestroySurface(dpy, surf);
	eglDestroyContext(dpy, ctx);
	eglTerminate(dpy);
	return 0;
}
