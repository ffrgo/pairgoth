<?php
/**
 * Plugin Name:       Pairgoth Publish
 * Plugin URI:        https://pairgoth.jeudego.org/
 * Description:       Receives pairings, results and standings pushed by pairgoth and publishes them on the club site.
 * Version:           0.31
 * Requires at least: 5.8
 * Requires PHP:      7.4
 * Author:            Pairgoth
 * Update URI:        https://pairgoth.jeudego.org/resources/pairgoth-publish.json
 * License:           GPLv2 or later
 * Text Domain:       pairgoth-publish
 * Domain Path:       /languages
 */

/*
 * Trust model — read this before deploying.
 *
 * Pairgoth pushes ready-made HTML fragments (tables plus their own <style> block); this plugin
 * stores them verbatim and echoes them verbatim. The shared secret is the only gate: anyone who
 * knows it can put arbitrary HTML on the site. That is a deliberate trade — sanitizing would
 * strip exactly what makes the payload self-contained. Consequences: serve the site over HTTPS,
 * keep the secret to the tournament laptop, and do not install this on a site whose secret you
 * would not equally trust with an editor account.
 */

if (!defined('ABSPATH')) exit;

const PGP_NS         = 'pairgoth/v1';
const PGP_CPT        = 'pairgoth_tournament';
const PGP_SECRET_OPT = 'pairgoth_publish_secret';
const PGP_CODE_META  = '_pairgoth_code';
const PGP_VERSION    = '0.31'; // pairgoth's version, set by version.sh
const PGP_REWRITE_OPT = 'pairgoth_publish_rewrite';

/** Views pairgoth can push. 'pairings' also carries results (same endpoint, richer table). */
function pgp_views() {
    return ['pairings' => __('Pairings & results', 'pairgoth-publish'),
            'standings' => __('Standings', 'pairgoth-publish')];
}

/* ------------------------------------------------------------------ updates */

/*
 * Not on wordpress.org: WordPress's own update check asks the host of the Update URI header, which
 * serves the latest version as {version, package, url}. Notices and auto-updates then work as usual.
 */
add_filter('update_plugins_pairgoth.jeudego.org', function ($update, $plugin_data, $plugin_file) {
    if ($plugin_file !== plugin_basename(__FILE__)) return $update;
    // a linked git checkout updates by git pull: the upgrader would delete it through the link
    if (is_link(WP_PLUGIN_DIR . '/' . dirname($plugin_file))) return $update;
    $response = wp_remote_get('https://pairgoth.jeudego.org/resources/pairgoth-publish.json', ['timeout' => 10]);
    if (is_wp_error($response) || wp_remote_retrieve_response_code($response) !== 200) return $update;
    $latest = json_decode(wp_remote_retrieve_body($response), true);
    if (!is_array($latest) || empty($latest['version']) || empty($latest['package'])) return $update;
    return $latest + ['slug' => 'pairgoth-publish'];
}, 10, 3);

/* ------------------------------------------------------------------ custom post type */

add_action('init', function () {
    load_plugin_textdomain('pairgoth-publish', false, dirname(plugin_basename(__FILE__)) . '/languages');
    register_post_type(PGP_CPT, [
        'labels' => [
            'name'          => __('Tournaments', 'pairgoth-publish'),
            'singular_name' => __('Tournament', 'pairgoth-publish'),
            'menu_name'     => __('Tournaments', 'pairgoth-publish'),
            'search_items'  => __('Search tournaments', 'pairgoth-publish'),
            'not_found'     => __('No tournament published yet', 'pairgoth-publish'),
        ],
        'public'       => true,
        'has_archive'  => true,
        'menu_icon'    => 'dashicons-grid-view',
        'supports'     => ['title', 'editor', 'excerpt', 'thumbnail'],
        'rewrite'      => ['slug' => 'tournaments'],
        'show_in_rest' => false,
        // Created by the webhook, not by hand: no "Add new" in the admin menu.
        'capabilities' => ['create_posts' => 'do_not_allow'],
        'map_meta_cap' => true,
    ]);
    // the /tournaments/ urls only resolve once WordPress regenerates its rewrite rules: do it once per
    // version, since an update by file copy or git pull runs no activation hook
    if (get_option(PGP_REWRITE_OPT) !== PGP_VERSION) {
        flush_rewrite_rules(false);
        update_option(PGP_REWRITE_OPT, PGP_VERSION);
    }
});

/** The tournament post for a pairgoth short name, or null. Matched on the stored raw code. */
function pgp_find_tournament($code) {
    $posts = get_posts([
        'post_type'        => PGP_CPT,
        'post_status'      => ['publish', 'draft', 'pending', 'private'],
        'numberposts'      => 1,
        'meta_key'         => PGP_CODE_META,
        'meta_value'       => $code,
        'suppress_filters' => false,
    ]);
    return $posts ? $posts[0] : null;
}

/**
 * The tournament post for a code, created on first push. The title is only ever set at creation
 * (the club renames it to something human; later pushes must not undo that).
 */
function pgp_ensure_tournament($code) {
    $post = pgp_find_tournament($code);
    if ($post) return $post;
    $id = wp_insert_post([
        'post_type'   => PGP_CPT,
        'post_status' => 'publish',
        'post_title'  => $code,
        'post_name'   => sanitize_title($code),
    ], true);
    if (is_wp_error($id)) return null;
    update_post_meta($id, PGP_CODE_META, $code);
    return get_post($id);
}

/* ------------------------------------------------------------------ storage */

function pgp_html_key($view, $round)  { return "_pairgoth_{$view}_{$round}"; }
function pgp_stamp_key($view, $round) { return "_pairgoth_{$view}_{$round}_time"; }

function pgp_store($post_id, $view, $round, $html) {
    // update_post_meta unslashes its input; pre-slash so backslashes in the CSS survive.
    update_post_meta($post_id, pgp_html_key($view, $round), wp_slash($html));
    update_post_meta($post_id, pgp_stamp_key($view, $round), time());
    update_post_meta($post_id, '_pairgoth_last_push', time());
}

function pgp_stored($post_id, $view, $round) {
    $html = get_post_meta($post_id, pgp_html_key($view, $round), true);
    return is_string($html) && $html !== '' ? $html : null;
}

/** What has been pushed so far: [ view => [rounds, ascending] ]. */
function pgp_available($post_id) {
    $found = [];
    foreach (array_keys(get_post_meta($post_id)) as $key) {
        if (preg_match('/^_pairgoth_([a-z]+)_(\d+)$/', $key, $m) && isset(pgp_views()[$m[1]])) {
            $found[$m[1]][] = (int) $m[2];
        }
    }
    foreach ($found as &$rounds) { sort($rounds); }
    return $found;
}

/* ------------------------------------------------------------------ webhook endpoints */

add_action('rest_api_init', function () {
    register_rest_route(PGP_NS, '/health', [
        'methods'             => 'GET',
        'callback'            => 'pgp_route_health',
        // Instance-scoped and exposes nothing but status/name/version: pairgoth checks it at startup.
        'permission_callback' => '__return_true',
    ]);
    foreach (array_keys(pgp_views()) as $view) {
        register_rest_route(PGP_NS, "/{$view}/(?P<code>[^/]+)/(?P<round>\d+)", [
            'methods'             => 'POST',
            'callback'            => function (WP_REST_Request $request) use ($view) { return pgp_route_publish($request, $view); },
            'permission_callback' => 'pgp_check_secret',
        ]);
    }
});

function pgp_route_health() {
    // publishing half only: pairgoth then hides its Sync / presence actions for this site
    return new WP_REST_Response([
        'status' => true, 'name' => get_bloginfo('name'), 'version' => PGP_VERSION,
        'capabilities' => ['pairings', 'standings'],
    ], 200);
}

function pgp_check_secret(WP_REST_Request $request) {
    $expected = (string) get_option(PGP_SECRET_OPT, '');
    if ($expected === '') {
        return new WP_Error('pairgoth_unconfigured',
            __('Pairgoth Publish has no shared secret set', 'pairgoth-publish'), ['status' => 503]);
    }
    $given = (string) $request->get_header('x-pairgoth-secret');
    if (!hash_equals($expected, $given)) {
        return new WP_Error('pairgoth_unauthorized',
            __('invalid X-Pairgoth-Secret', 'pairgoth-publish'), ['status' => 401]);
    }
    return true;
}

function pgp_route_publish(WP_REST_Request $request, $view) {
    $code  = (string) $request['code'];
    $round = (int) $request['round'];
    // Same charset pairgoth enforces on the short name.
    if (!preg_match('/^[-a-zA-Z0-9_.]{1,64}$/', $code)) return pgp_error('invalid tournament code', 400);
    $html = $request->get_body();
    if (trim($html) === '') return pgp_error('empty body', 400);
    $post = pgp_ensure_tournament($code);
    if (!$post) return pgp_error('could not create the tournament page', 500);
    pgp_store($post->ID, $view, $round, $html);
    return new WP_REST_Response(['status' => true, 'url' => get_permalink($post)], 200);
}

/** Pairgoth's error shape. `error` duplicates `message` for pairgoth releases up to 0.26, whose UI
 *  only ever read `error` on a non-2xx body and would show "unknown error" instead of the reason. */
function pgp_error($message, $status) {
    return new WP_REST_Response(['status' => false, 'message' => $message, 'error' => $message], $status);
}

/** Same shape for the errors WordPress itself produces on our routes (auth, 404, bad method). */
add_filter('rest_post_dispatch', function ($result, $server, $request) {
    if (strpos($request->get_route(), '/' . PGP_NS) !== 0) return $result;
    $data = $result instanceof WP_REST_Response ? $result->get_data() : null;
    if (is_array($data) && isset($data['code'], $data['message']) && !isset($data['status'])) {
        $result->set_data(['status' => false, 'message' => $data['message'], 'error' => $data['message']]);
    }
    return $result;
}, 10, 3);

/* ------------------------------------------------------------------ front-end rendering */

/**
 * One published view, preceded by its navigation. Every published round is in the page, each in
 * its pane, all but the current one hidden: the navigation switches them in place (see the script
 * below), so the host page's own tabs and scroll position stay as they are. $html is echoed
 * verbatim — see the trust model at the top of this file.
 */
function pgp_render($post_id, $view = null, $round = null, $nav = true, $pinned = false) {
    $available = pgp_available($post_id);
    // A pinned view (shortcode view="…") shows that view only, never another one in its place,
    // and keeps its round to itself: several embeds can share a page.
    if ($pinned) {
        $available = isset($available[$view]) ? [$view => $available[$view]] : [];
    }
    if (!$available) {
        return '<p class="pairgoth-empty">' . esc_html__('Nothing published yet.', 'pairgoth-publish') . '</p>';
    }
    $view = $view && isset($available[$view]) ? $view : array_key_first($available);
    $rounds = $available[$view];
    $round = ($round !== null && in_array((int) $round, $rounds, true)) ? (int) $round : pgp_latest_round($post_id, $view, $rounds);
    if (pgp_stored($post_id, $view, $round) === null) {
        return '<p class="pairgoth-empty">' . esc_html__('Nothing published yet.', 'pairgoth-publish') . '</p>';
    }
    // each view opens on the round asked for, else on its round published last
    $current = [];
    foreach ($available as $v => $rs) {
        $current[$v] = $v === $view ? $round : pgp_latest_round($post_id, $v, $rs);
    }
    $out = $nav ? pgp_nav($available, $view, $current, $pinned ? pgp_round_param($view) : null) : '';
    $panes = $nav ? $available : [$view => [$round]];
    foreach ($panes as $v => $rs) {
        foreach ($rs as $r) {
            $html = pgp_stored($post_id, $v, $r);
            if ($html === null) continue;
            $out .= sprintf('<div class="pairgoth-pane" data-view="%s" data-round="%d"%s>',
                    esc_attr($v), $r, $v === $view && $r === $round ? '' : ' hidden')
                . pgp_stamp($post_id, $v, $r) . $html . '</div>';
        }
    }
    $anchor = $pinned ? 'pairgoth-' . $view : 'pairgoth';
    return '<div class="pairgoth-publish" id="' . esc_attr($anchor) . '">' . $out . '</div>';
}

function pgp_stamp($post_id, $view, $round) {
    $stamp = (int) get_post_meta($post_id, pgp_stamp_key($view, $round), true);
    return $stamp ? '<p class="pairgoth-stamp">' . esc_html(sprintf(
        /* translators: %s: date and time of the last publication */
        __('Published %s', 'pairgoth-publish'),
        wp_date(get_option('date_format') . ' ' . get_option('time_format'), $stamp))) . '</p>' : '';
}

/**
 * The round of a view published last, shown first: a mistaken publish of a later round must not
 * hide the ones that follow. Equal or missing times fall back to the highest round.
 */
function pgp_latest_round($post_id, $view, $rounds) {
    $latest = end($rounds);
    $time = -1;
    foreach ($rounds as $r) {
        $t = (int) get_post_meta($post_id, pgp_stamp_key($view, $r), true);
        if ($t >= $time) {
            $time = $t;
            $latest = $r;
        }
    }
    return $latest;
}

/**
 * View tabs + one round list per view, as plain links carrying pgv/pgr on the current URL (or, for
 * a pinned view, its own $round_param, leaving the other embeds' parameters on the URL). The script
 * switches panes in place; the links themselves still work in a new tab or without the script.
 * A list with a single entry would be a link to the page itself: not rendered.
 */
function pgp_nav($available, $view, $current, $round_param = null) {
    $labels = pgp_views();
    $here = remove_query_arg($round_param ? [$round_param] : ['pgv', 'pgr']);
    $out = '';
    if (count($available) > 1) {
        $out .= '<ul class="pairgoth-views">';
        foreach (array_keys($available) as $v) {
            // another view opens on its own default round
            $out .= sprintf('<li class="%s"><a href="%s" data-view="%s">%s</a></li>',
                $v === $view ? 'current' : '', esc_url(add_query_arg(['pgv' => $v], $here)),
                esc_attr($v), esc_html($labels[$v]));
        }
        $out .= '</ul>';
    }
    foreach ($available as $v => $rounds) {
        if (count($rounds) < 2) continue;
        $out .= sprintf('<ul class="pairgoth-rounds" data-view="%s"%s>', esc_attr($v), $v === $view ? '' : ' hidden');
        foreach ($rounds as $r) {
            $target = add_query_arg($round_param ? [$round_param => $r] : ['pgv' => $v, 'pgr' => $r], $here);
            $out .= sprintf('<li class="%s"><a href="%s" data-view="%s" data-round="%d">%s</a></li>',
                $r === $current[$v] ? 'current' : '', esc_url($target), esc_attr($v), $r,
                esc_html(sprintf(/* translators: %d: round number */ __('R%d', 'pairgoth-publish'), $r)));
        }
        $out .= '</ul>';
    }
    return $out === '' ? '' : '<nav class="pairgoth-nav">' . $out . '</nav>';
}

/**
 * [pairgoth code="20260712-club" view="standings" round="3" nav="yes"]
 * With view="pairings" or view="standings", the embed shows that view only (see pgp_render).
 */
add_shortcode('pairgoth', function ($atts) {
    $atts = shortcode_atts(['code' => '', 'view' => '', 'round' => '', 'nav' => 'yes'], $atts, 'pairgoth');
    $post = $atts['code'] ? pgp_find_tournament($atts['code']) : null;
    if (!$post) {
        return '<p class="pairgoth-empty">' . esc_html__('Unknown tournament.', 'pairgoth-publish') . '</p>';
    }
    $view = sanitize_key($atts['view']);
    $pinned = $view !== '';
    return pgp_render($post->ID,
        $pinned ? $view : pgp_query_view(),
        $atts['round'] !== '' ? (int) $atts['round'] : pgp_query_round($pinned ? pgp_round_param($view) : 'pgr'),
        $atts['nav'] !== 'no',
        $pinned);
});

function pgp_round_param($view) { return 'pgr_' . $view; }
function pgp_query_view()  { return isset($_GET['pgv']) ? sanitize_key(wp_unslash($_GET['pgv'])) : null; }
function pgp_query_round($param = 'pgr') { return isset($_GET[$param]) ? (int) $_GET[$param] : null; }

/**
 * The tournament page shows its published content with no shortcode needed. Priority 20 keeps the
 * appended tables clear of wpautop (priority 10).
 */
add_filter('the_content', function ($content) {
    if (!is_singular(PGP_CPT) || !in_the_loop() || !is_main_query()) return $content;
    return $content . pgp_render(get_the_ID(), pgp_query_view(), pgp_query_round());
}, 20);

add_action('wp_enqueue_scripts', function () {
    $post = get_post();
    if (!is_singular(PGP_CPT) && !($post && has_shortcode($post->post_content, 'pairgoth'))) return;
    // Navigation only: the published tables carry their own styles.
    wp_register_style('pairgoth-publish', false, [], PGP_VERSION);
    wp_enqueue_style('pairgoth-publish');
    // Prefixed by the wrapper, to outweigh themes' rules on page content; the list resets need
    // !important too, since themes style content lists by id (Divi: #left-area ul { list-style-type: disc }).
    wp_add_inline_style('pairgoth-publish', '
.pairgoth-publish .pairgoth-nav ul { display: flex; flex-wrap: wrap; list-style: none !important; margin: 0 !important; padding: 0 !important; }
.pairgoth-publish .pairgoth-nav li { list-style: none !important; margin: 0; padding: 0; }
.pairgoth-publish .pairgoth-nav li::before { content: none; }
.pairgoth-publish .pairgoth-nav a { text-decoration: none; }
.pairgoth-publish .pairgoth-views { gap: .25em; border-bottom: 1px solid rgba(128,128,128,.4); }
.pairgoth-publish .pairgoth-views li { margin-bottom: -1px; }
.pairgoth-publish .pairgoth-views a { display: inline-block; padding: .25em .9em; border: 1px solid transparent; border-radius: .4em .4em 0 0; }
.pairgoth-publish .pairgoth-views li.current a { font-weight: bold; border-color: rgba(128,128,128,.4); border-bottom-color: #fff; background: #fff; border-bottom-color: Canvas; background: Canvas; }
.pairgoth-publish .pairgoth-rounds { gap: .6em; margin-top: .5em; }
.pairgoth-publish .pairgoth-rounds a { text-decoration: underline; }
.pairgoth-publish .pairgoth-rounds li.current a { font-weight: bold; text-decoration: none; }
.pairgoth-publish .pairgoth-stamp { font-size: .85em; font-style: italic; opacity: .7; }
.pairgoth-publish [hidden] { display: none !important; }');
    // The nav switches panes in place, and puts the choice in the address bar for a reload or a
    // shared link. A modified click (new tab) follows the link as usual.
    wp_register_script('pairgoth-publish', false, [], PGP_VERSION, true);
    wp_enqueue_script('pairgoth-publish');
    wp_add_inline_script('pairgoth-publish', '
document.addEventListener("click", function (e) {
    var a = e.target.closest && e.target.closest(".pairgoth-nav a[data-view]");
    if (!a || e.button !== 0 || e.ctrlKey || e.metaKey || e.shiftKey || e.altKey) return;
    var box = a.closest(".pairgoth-publish"), view = a.getAttribute("data-view"), round = a.getAttribute("data-round");
    if (round === null) {
        var chosen = box.querySelector(".pairgoth-rounds[data-view=\\"" + view + "\\"] li.current a")
            || box.querySelector(".pairgoth-pane[data-view=\\"" + view + "\\"]");
        if (!chosen) return;
        round = chosen.getAttribute("data-round");
    }
    e.preventDefault();
    box.querySelectorAll(".pairgoth-pane").forEach(function (pane) {
        pane.hidden = pane.getAttribute("data-view") !== view || pane.getAttribute("data-round") !== round;
    });
    box.querySelectorAll(".pairgoth-views a").forEach(function (link) {
        link.parentNode.classList.toggle("current", link.getAttribute("data-view") === view);
    });
    box.querySelectorAll(".pairgoth-rounds").forEach(function (list) {
        list.hidden = list.getAttribute("data-view") !== view;
        list.querySelectorAll("a").forEach(function (link) {
            if (!list.hidden) link.parentNode.classList.toggle("current", link.getAttribute("data-round") === round);
        });
    });
    var url = new URL(location.href);
    new URL(a.href).searchParams.forEach(function (value, key) { url.searchParams.set(key, value); });
    if (a.getAttribute("data-round") === null) url.searchParams.delete("pgr");
    history.replaceState(history.state, "", url);
});');
});

/* ------------------------------------------------------------------ admin */

add_filter('manage_' . PGP_CPT . '_posts_columns', function ($columns) {
    $columns['pgp_code'] = __('Pairgoth code', 'pairgoth-publish');
    $columns['pgp_last'] = __('Last publication', 'pairgoth-publish');
    return $columns;
});

add_action('manage_' . PGP_CPT . '_posts_custom_column', function ($column, $post_id) {
    if ($column === 'pgp_code') {
        echo '<code>' . esc_html(get_post_meta($post_id, PGP_CODE_META, true)) . '</code>';
    } elseif ($column === 'pgp_last') {
        $stamp = (int) get_post_meta($post_id, '_pairgoth_last_push', true);
        echo $stamp ? esc_html(wp_date(get_option('date_format') . ' ' . get_option('time_format'), $stamp)) : '—';
    }
}, 10, 2);

/**
 * The code is the webhook's routing key, so it must stay editable: renaming a tournament's short
 * name in pairgoth mid-event otherwise strands the rounds already published on the old page.
 */
add_action('add_meta_boxes', function () {
    add_meta_box('pgp-code', __('Pairgoth code', 'pairgoth-publish'), function ($post) {
        wp_nonce_field('pgp_code_' . $post->ID, 'pgp_code_nonce');
        printf('<input type="text" name="pgp_code" class="widefat code" value="%s"/>',
            esc_attr(get_post_meta($post->ID, PGP_CODE_META, true)));
        echo '<p class="description">' .
            esc_html__('The tournament short name pairgoth publishes under. Change it only to follow a rename made in pairgoth.', 'pairgoth-publish') .
            '</p>';
    }, PGP_CPT, 'side');
});

add_action('save_post_' . PGP_CPT, function ($post_id) {
    if (!isset($_POST['pgp_code'], $_POST['pgp_code_nonce'])) return;
    if (!wp_verify_nonce(sanitize_key(wp_unslash($_POST['pgp_code_nonce'])), 'pgp_code_' . $post_id)) return;
    if (!current_user_can('edit_post', $post_id)) return;
    $code = trim(sanitize_text_field(wp_unslash($_POST['pgp_code'])));
    $other = pgp_find_tournament($code);
    if (!preg_match('/^[-a-zA-Z0-9_.]{1,64}$/', $code)) {
        $refused = __('Code refused: only letters, digits, dot, dash and underscore.', 'pairgoth-publish');
    } elseif ($other && $other->ID !== $post_id) {
        // One page per code, or a push would have two candidates to overwrite.
        $refused = sprintf(/* translators: %s: the other tournament's title */
            __('Code refused: already used by “%s”.', 'pairgoth-publish'), get_the_title($other));
    }
    if (isset($refused)) set_transient('pgp_notice_' . $post_id, $refused, 60);
    else update_post_meta($post_id, PGP_CODE_META, $code);
});

add_action('admin_notices', function () {
    $post_id = get_the_ID();
    if (!$post_id || !($notice = get_transient('pgp_notice_' . $post_id))) return;
    delete_transient('pgp_notice_' . $post_id);
    printf('<div class="notice notice-error is-dismissible"><p>%s</p></div>', esc_html($notice));
});

add_action('admin_menu', function () {
    add_options_page(__('Pairgoth Publish', 'pairgoth-publish'), __('Pairgoth Publish', 'pairgoth-publish'),
        'manage_options', 'pairgoth-publish', 'pgp_settings_page');
});

add_action('admin_init', function () {
    register_setting('pairgoth-publish', PGP_SECRET_OPT, ['type' => 'string', 'sanitize_callback' => 'trim']);
});

function pgp_settings_page() {
    if (!current_user_can('manage_options')) return;
    $secret = (string) get_option(PGP_SECRET_OPT, '');
    ?>
    <div class="wrap">
        <h1><?php esc_html_e('Pairgoth Publish', 'pairgoth-publish'); ?></h1>
        <p><?php esc_html_e('Put these two lines in the pairgoth.properties file of the tournament laptop:', 'pairgoth-publish'); ?></p>
        <pre style="padding:1em;background:#fff;border:1px solid #ccd0d4;overflow:auto">webhook.url    = <?php echo esc_html(rest_url(PGP_NS)); ?>
webhook.secret = <?php echo esc_html($secret !== '' ? $secret : '(set a secret below)'); ?></pre>
        <form action="options.php" method="post">
            <?php settings_fields('pairgoth-publish'); ?>
            <table class="form-table" role="presentation">
                <tr>
                    <th scope="row"><label for="pgp-secret"><?php esc_html_e('Shared secret', 'pairgoth-publish'); ?></label></th>
                    <td>
                        <input name="<?php echo esc_attr(PGP_SECRET_OPT); ?>" id="pgp-secret" type="text"
                               class="regular-text code" value="<?php echo esc_attr($secret); ?>"
                               autocomplete="off" spellcheck="false"/>
                        <p class="description">
                            <?php esc_html_e('Any long random string. Anyone holding it can publish HTML on this site, so keep it to the tournament laptop and serve this site over HTTPS.', 'pairgoth-publish'); ?>
                        </p>
                        <?php if ($secret === ''): ?>
                            <p class="description"><code><?php echo esc_html(wp_generate_password(32, false)); ?></code>
                                — <?php esc_html_e('a freshly generated one, if you need it.', 'pairgoth-publish'); ?></p>
                        <?php endif; ?>
                    </td>
                </tr>
            </table>
            <?php submit_button(); ?>
        </form>
        <h2><?php esc_html_e('Displaying a tournament', 'pairgoth-publish'); ?></h2>
        <p><?php esc_html_e('Each tournament gets its own page as soon as pairgoth publishes to it. To embed one in an existing page instead:', 'pairgoth-publish'); ?></p>
        <p><code>[pairgoth code="20260712-club"]</code> —
            <?php esc_html_e('optional attributes: view="pairings|standings", round="3", nav="no".', 'pairgoth-publish'); ?></p>
    </div>
    <?php
}
