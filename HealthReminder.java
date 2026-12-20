package healthreminder;

import com.mythicscape.batclient.interfaces.BatClientPlugin;
import com.mythicscape.batclient.interfaces.BatWindow;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.Random;
import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import java.awt.Image;
import java.awt.image.BufferedImage;

/**
 * Health reminders for long gaming sessions: stretch, drink water, rest your eyes.
 *
 * The reminder appears as a small always-on-top box in the corner of the screen. It never
 * takes keyboard focus, so it cannot swallow what you are typing into the game. It only
 * reminds you; it never sends anything to the game.
 *
 * If the client has been idle or frozen for more than two minutes (computer asleep, you were
 * away), the timers restart, since you presumably already got up and stretched something...
 */
public class HealthReminder extends BatClientPlugin {

    static final class Reminder {
        final String key, name, heading;
        final String[] tips;
        boolean enabled;
        int minutes;
        long dueAt;
        boolean notified;

        Reminder(String key, String name, String heading, boolean enabled, int minutes, String... tips) {
            this.key = key;
            this.name = name;
            this.heading = heading;
            this.enabled = enabled;
            this.minutes = minutes;
            this.tips = tips;
        }

        void reset(long now) {
            dueAt = now + minutes * 60000L;
            notified = false;
        }
    }

    /**
     * Loads healthreminder.png, scaled to fit the given width. Looks for a file first (next to the
     * plugin jar, in the client's plugins folder, the client folder, your home folder), so you can
     * swap the picture without rebuilding. If there is none, it uses the copy bundled in the jar.
     * Returns null if no picture is found.
     */
    private JLabel loadPicture(int maxWidth) {
        try {
            String dir = null;
            try { dir = getBaseDirectory(); } catch (Throwable t) { /* use the other places */ }
            File jarDir = null;
            try {
                // the folder that contains HealthReminder.jar, i.e. the plugins folder
                jarDir = new File(HealthReminder.class.getProtectionDomain()
                        .getCodeSource().getLocation().toURI()).getParentFile();
            } catch (Throwable t) { /* fall back to the paths below */ }
            File[] candidates = {
                jarDir == null ? null : new File(jarDir, "healthreminder.png"),
                dir == null ? null : new File(dir, "plugins/healthreminder.png"),
                dir == null ? null : new File(dir, "healthreminder.png"),
                new File(System.getProperty("user.home"), "healthreminder.png")
            };
            BufferedImage img = null;
            for (File f : candidates) {
                if (f == null || !f.exists()) continue;
                try {
                    img = ImageIO.read(f);
                } catch (IOException e) {
                    img = null;
                }
                if (img != null) break;
            }
            if (img == null) { // fall back to the copy inside the jar
                java.net.URL res = HealthReminder.class.getResource("/healthreminder.png");
                if (res != null) img = ImageIO.read(res);
            }
            if (img == null) return null;
            int w = Math.min(maxWidth, img.getWidth());
            int h = img.getHeight() * w / img.getWidth();
            JLabel l = new JLabel(new ImageIcon(img.getScaledInstance(w, h, Image.SCALE_SMOOTH)));
            l.setAlignmentX(0f);
            return l;
        } catch (Throwable t) {
            return null; // no picture, no problem
        }
    }

    static final long AWAY_GAP_MS = 120000L;

    final List<Reminder> items = new ArrayList<Reminder>();
    boolean beep = true;
    boolean paused = false;
    int snoozeMin = 5;
    private long pausedAt = 0;
    private long lastTick = 0;
    File file;
    private final Random rnd = new Random();

    // UI
    private BatWindow window;
    private Timer timer;
    private JCheckBox[] boxes;
    private JSpinner[] spins;
    private JLabel[] counts;
    private JLabel statusLbl;
    private JDialog dialog;
    private List<Reminder> shown = new ArrayList<Reminder>();

    private static final Color BG = new Color(0x1e1e24);
    private static final Color FG = new Color(0xe8e8ee);
    private static final Color MUTE = new Color(0x9a9aa8);
    private static final Color ACC = new Color(0x9a85ff);

    // I am no expert when it comes to wellness, so these are recommendations for random
    // sources I quickly googled: drink a glass every hour, stretch every 60-90 minutes
    // and look faraway every 20minutes for 20seconds.
    public HealthReminder() {
        items.add(new Reminder("stretch", "Stretch", "Time to stretch", true, 75,
                "Stand up and walk around for a minute.",
                "Roll your shoulders backwards ten times.",
                "Tilt your head slowly to each side and hold for 15 seconds.",
                "Reach both arms overhead and stretch your whole back.",
                "Stretch each wrist: arm out, palm up, pull the fingers back gently for 15 seconds.",
                "Clasp your hands behind your back and open up your chest.",
                "Stand and twist gently left and right to loosen your spine."));
        items.add(new Reminder("water", "Drink water", "Drink some water", true, 60,
                "Have a glass of water.",
                "Refill your bottle while you are up."));
        items.add(new Reminder("eyes", "Rest eyes", "Rest your eyes", false, 20,
                "Look at something about six metres away for 20 seconds.",
                "Blink slowly a few times and relax your eyes."));
    }

    @Override
    public String getName() {
        return "HealthReminder";
    }

    @Override
    public void loadPlugin() {
        file = locate();
        loadSettings();
        long now = System.currentTimeMillis();
        for (Reminder r : items) r.reset(now);
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                buildUi();
                if (timer == null) {
                    timer = new Timer(1000, new ActionListener() {
                        public void actionPerformed(ActionEvent e) {
                            tick(System.currentTimeMillis());
                        }
                    });
                    timer.start();
                }
            }
        });
    }

    /** Typing $HealthReminder on the client command line brings the window back. */
    @Override
    public void process(Object data) {
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                buildUi();
            }
        });
    }

    // ---------- settings ----------
    private File locate() {
        String dir = null;
        try {
            dir = getBaseDirectory();
        } catch (Throwable t) {
            dir = null;
        }
        String[] dirs = {dir, System.getProperty("user.home")};
        for (String d : dirs) {
            if (d == null) continue;
            File f = new File(d, "healthreminder.properties");
            try {
                if (f.exists() ? f.canWrite() : f.getParentFile().canWrite()) return f;
            } catch (SecurityException e) {
                // try the next one
            }
        }
        return new File("healthreminder.properties");
    }

    void loadSettings() {
        if (file == null || !file.exists()) return;
        Properties p = new Properties();
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            p.load(in);
        } catch (IOException e) {
            return;
        } finally {
            if (in != null) try { in.close(); } catch (IOException e) { /* ignore */ }
        }
        beep = !"false".equals(p.getProperty("beep"));
        snoozeMin = parse(p.getProperty("snooze"), snoozeMin, 1, 60);
        for (Reminder r : items) {
            String en = p.getProperty(r.key + ".enabled");
            if (en != null) r.enabled = "true".equals(en);
            r.minutes = parse(p.getProperty(r.key + ".minutes"), r.minutes, 1, 480);
        }
    }

    private static int parse(String s, int def, int min, int max) {
        try {
            int v = Integer.parseInt(s.trim());
            return Math.max(min, Math.min(max, v));
        } catch (Exception e) {
            return def;
        }
    }

    void saveSettings() {
        if (file == null) return;
        Properties p = new Properties();
        p.setProperty("beep", String.valueOf(beep));
        p.setProperty("snooze", String.valueOf(snoozeMin));
        for (Reminder r : items) {
            p.setProperty(r.key + ".enabled", String.valueOf(r.enabled));
            p.setProperty(r.key + ".minutes", String.valueOf(r.minutes));
        }
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(file);
            p.store(out, "Health reminder settings");
        } catch (IOException e) {
            setStatus("Could not save settings: " + e.getMessage());
        } finally {
            if (out != null) try { out.close(); } catch (IOException e) { /* ignore */ }
        }
    }

    // ---------- logic ----------
    /** Reminders that are due now and have not been shown yet. */
    List<Reminder> collectDue(long now) {
        List<Reminder> out = new ArrayList<Reminder>();
        for (Reminder r : items) if (r.enabled && !r.notified && now >= r.dueAt) out.add(r);
        return out;
    }

    void markDone(List<Reminder> list, long now) {
        for (Reminder r : list) r.reset(now);
    }

    void snooze(List<Reminder> list, long now) {
        for (Reminder r : list) {
            r.dueAt = now + snoozeMin * 60000L;
            r.notified = false;
        }
    }

    void resetAll(long now) {
        for (Reminder r : items) r.reset(now);
    }

    void setPaused(boolean p, long now) {
        if (p == paused) return;
        paused = p;
        if (p) {
            pausedAt = now;
        } else {
            long gap = now - pausedAt;
            for (Reminder r : items) r.dueAt += gap;
        }
    }

    void tick(long now) {
        if (lastTick > 0 && now - lastTick > AWAY_GAP_MS && !paused) {
            resetAll(now); // the computer slept or you were away
            setStatus("Welcome back. Timers restarted.");
        }
        lastTick = now;
        updateLabels(now);
        if (paused || !shown.isEmpty()) return;
        List<Reminder> due = collectDue(now);
        if (!due.isEmpty()) showReminder(due);
    }

    // ---------- reminder pop-up ----------
    private void showReminder(final List<Reminder> due) {
        shown = new ArrayList<Reminder>(due);
        for (Reminder r : due) r.notified = true;
        if (beep) {
            try {
                Toolkit.getDefaultToolkit().beep();
            } catch (Throwable t) {
                // no sound available
            }
        }
        StringBuilder html = new StringBuilder("<html><body style='width:260px'>");
        for (Reminder r : due) {
            html.append("<p><b>").append(r.heading).append("</b><br>")
                    .append(r.tips[rnd.nextInt(r.tips.length)]).append("</p>");
        }
        html.append("</body></html>");
        try {
            if (dialog != null) dialog.dispose();
            dialog = new JDialog((java.awt.Frame) null, "Break time", false);
            dialog.setAlwaysOnTop(true);
            dialog.setFocusableWindowState(false); // never steal keystrokes from the game
            dialog.setAutoRequestFocus(false);
            dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            dialog.addWindowListener(new WindowAdapter() {
                public void windowClosing(WindowEvent e) {
                    answer(false);
                }
            });
            JPanel p = new JPanel();
            p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
            p.setBackground(BG);
            p.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
            JLabel l = new JLabel(html.toString());
            l.setForeground(FG);
            l.setAlignmentX(0f);
            p.add(l);
            JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 4));
            btns.setBackground(BG);
            btns.setAlignmentX(0f);
            JButton done = new JButton("Done");
            done.setFocusable(false);
            done.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    answer(true);
                }
            });
            JButton snz = new JButton("Snooze " + snoozeMin + " min");
            snz.setFocusable(false);
            snz.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    answer(false);
                }
            });
            btns.add(done);
            btns.add(snz);
            p.add(btns);
            dialog.getContentPane().add(p);
            dialog.pack();
            java.awt.Rectangle area = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            dialog.setLocation(area.x + area.width - dialog.getWidth() - 20,
                    area.y + area.height - dialog.getHeight() - 20);
            dialog.setVisible(true);
        } catch (Throwable t) {
            // No pop-up possible (for example no display): show it in the panel instead.
            StringBuilder s = new StringBuilder();
            for (Reminder r : due) s.append(r.heading).append(". ");
            setStatus(s + "Press Done on the reminder to restart its timer.");
            shown = new ArrayList<Reminder>();
        }
    }

    private void answer(boolean done) {
        long now = System.currentTimeMillis();
        if (done) markDone(shown, now);
        else snooze(shown, now);
        shown = new ArrayList<Reminder>();
        if (dialog != null) {
            dialog.dispose();
            dialog = null;
        }
        updateLabels(now);
    }

    // ---------- UI ----------
    private static <T extends JComponent> T style(T c) {
        c.setBackground(BG);
        c.setForeground(FG);
        c.setAlignmentX(0f);
        return c;
    }

    private static JPanel row() {
        return style(new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2)));
    }

    private void setStatus(String s) {
        if (statusLbl != null) statusLbl.setText(s.isEmpty() ? " " : s);
    }

    private void buildUi() {
        if (window != null) {
            try {
                window.close();
            } catch (Throwable t) {
                // ignore
            }
        }
        JPanel root = style(new JPanel());
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JLabel title = style(new JLabel("Health reminders"));
        title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));
        title.setForeground(ACC);
        root.add(title);
        root.add(Box.createVerticalStrut(6));

        int n = items.size();
        boxes = new JCheckBox[n];
        spins = new JSpinner[n];
        counts = new JLabel[n];
        for (int i = 0; i < n; i++) {
            final Reminder r = items.get(i);
            JPanel top = row();
            boxes[i] = style(new JCheckBox(r.name, r.enabled));
            boxes[i].setFocusable(false);
            final JCheckBox cb = boxes[i];
            cb.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    r.enabled = cb.isSelected();
                    r.reset(System.currentTimeMillis());
                    saveSettings();
                    updateLabels(System.currentTimeMillis());
                }
            });
            top.add(cb);
            top.add(style(new JLabel("every")));
            spins[i] = new JSpinner(new SpinnerNumberModel(r.minutes, 1, 480, 1));
            final JSpinner sp = spins[i];
            sp.addChangeListener(new javax.swing.event.ChangeListener() {
                public void stateChanged(javax.swing.event.ChangeEvent e) {
                    r.minutes = ((Number) sp.getValue()).intValue();
                    r.reset(System.currentTimeMillis());
                    saveSettings();
                    updateLabels(System.currentTimeMillis());
                }
            });
            top.add(sp);
            top.add(style(new JLabel("min")));
            root.add(top);
            JPanel bot = row();
            counts[i] = style(new JLabel(" "));
            counts[i].setForeground(MUTE);
            counts[i].setPreferredSize(new Dimension(130, 22));
            bot.add(counts[i]);
            JButton done = new JButton("Done now");
            done.setFocusable(false);
            done.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    r.reset(System.currentTimeMillis());
                    updateLabels(System.currentTimeMillis());
                }
            });
            bot.add(done);
            root.add(bot);
        }

        root.add(Box.createVerticalStrut(6));
        JPanel opts = row();
        final JCheckBox pause = style(new JCheckBox("Pause", paused));
        pause.setFocusable(false);
        pause.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                setPaused(pause.isSelected(), System.currentTimeMillis());
                updateLabels(System.currentTimeMillis());
            }
        });
        opts.add(pause);
        final JCheckBox bp = style(new JCheckBox("Beep", beep));
        bp.setFocusable(false);
        bp.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                beep = bp.isSelected();
                saveSettings();
            }
        });
        opts.add(bp);
        root.add(opts);

        JPanel acts = row();
        JButton brk = new JButton("I took a break");
        brk.setFocusable(false);
        brk.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                resetAll(System.currentTimeMillis());
                updateLabels(System.currentTimeMillis());
                setStatus("Timers restarted.");
            }
        });
        acts.add(brk);
        JButton test = new JButton("Test reminder");
        test.setFocusable(false);
        test.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (shown.isEmpty()) showReminder(Arrays.asList(items.get(0), items.get(1)));
            }
        });
        acts.add(test);
        root.add(acts);
        statusLbl = style(new JLabel(" "));
        statusLbl.setForeground(MUTE);
        root.add(statusLbl);

        JScrollPane outer = new JScrollPane(root);
        outer.setBorder(null);


        // First tab: just the picture. Second tab: all settings.
        JPanel picPanel = new JPanel(new java.awt.GridBagLayout());
        picPanel.setBackground(BG);
        JLabel pic = loadPicture(300);
        if (pic != null) {
            pic.setAlignmentX(0.5f);
            picPanel.add(pic);
        } else {
            JLabel hint = new JLabel("<html><body style='width:240px;text-align:center'>"
                    + "No picture found. Put healthreminder.png in the plugins folder or bundle it in the jar.</body></html>");
            hint.setForeground(MUTE);
            picPanel.add(hint);
        }
        try {
            window = getClientGUI().createBatWindow("Health reminders", 40, 40, 330, 400);
            JPanel wrap = new JPanel(new java.awt.BorderLayout());
            wrap.add(outer, java.awt.BorderLayout.CENTER);
            if (window.getTabCount() > 0) {
                window.setPanelAtTab(0, "Health", picPanel);   // fill the existing first tab
                while (window.getTabCount() > 1) {              // drop any extra tabs
                    window.removeTabAt(window.getTabCount() - 1);
                }
            } else {
                window.newTab("Health", picPanel);              // no default tab: add one
            }
            window.newTab("Settings", wrap);
            window.setVisible(true);
        } catch (Throwable t) {
            setStatus("Could not create window: " + t);
        }
        updateLabels(System.currentTimeMillis());
    }

    private void updateLabels(long now) {
        if (counts == null) return;
        for (int i = 0; i < items.size(); i++) {
            Reminder r = items.get(i);
            String t;
            if (!r.enabled) t = "off";
            else if (paused) t = "paused";
            else if (r.notified || now >= r.dueAt) t = "due now";
            else {
                long s = (r.dueAt - now + 999) / 1000;
                t = String.format("next in %d:%02d", s / 60, s % 60);
            }
            counts[i].setText(t);
        }
    }
}
