package me.ros;

import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import static me.ros.Ui.*;
final class StudioArt {
    private StudioArt() {}

    static Graphics2D graphics(Graphics source) {
        Graphics2D g = (Graphics2D)source.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        return g;
    }

    record Glyph(String name, int size) implements Icon {
        public int getIconHeight() {
            return size;
        }
        public int getIconWidth() {
            return size;
        }

        public void paintIcon(Component c, Graphics source, int x, int y) {
            Graphics2D g = graphics(source);
            g.translate(x, y);
            g.scale(size/16., size/16.);
            g.setColor(c == null ? LIME : c.getForeground());
            g.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (name) {
                case "logo" -> {
                    g.setColor(LIME);
                    g.fillRoundRect(0, 0, 16, 16, 5, 5);
                    g.setColor(BG);
                    for (int i = 0; i<5; i++) {
                        int h = new int[] {
                            1, 4, 2, 5, 1
                        }[i];
                        g.drawLine(4+i*2, 8-h, 4+i*2, 8+h);
                    }
                }
                case "mute" -> {
                    boolean muted = ((JCheckBox)c).isSelected();
                    g.setColor(muted ? COLORS[1] : LINE);
                    g.fillRoundRect(0, 0, 16, 16, 5, 5);
                    g.setColor(muted ? BG : DIM);
                    g.drawPolyline(new int[] {
                        4, 4, 8, 12, 12
                        }, new int[] {
                        11, 5, 9, 5, 11
                        }, 5);
                }
                case "Play" -> g.fillPolygon(new int[] {
                    3, 14, 3
                    }, new int[] {
                    1, 8, 15
                    }, 3);
                case "Stop" -> g.fillRoundRect(2, 2, 12, 12, 3, 3);
                case "Rewind" -> {
                    g.drawLine(2, 3, 2, 13);
                    g.fillPolygon(new int[] {
                        14, 4, 14
                        }, new int[] {
                        2, 8, 14
                        }, 3);
                }
                case "Save" -> {
                    g.drawRoundRect(2, 2, 12, 12, 2, 2);
                    g.drawRect(5, 9, 6, 5);
                    g.drawLine(6, 5, 10, 5);
                }
                case "Undo", "Redo" -> {
                    if (name.equals("Redo")) {
                        g.translate(16, 0);
                        g.scale(-1, 1);
                    }
                    g.drawPolyline(new int[] {
                        6, 2, 6
                        }, new int[] {
                        2, 6, 10
                        }, 3);
                    g.drawLine(2, 6, 9, 6);
                    g.drawArc(5, 6, 9, 10, 90, -110);
                }
                case "Export 24-bit WAV" -> {
                    g.drawLine(8, 2, 8, 11);
                    g.drawPolyline(new int[] {
                        4, 8, 12
                        }, new int[] {
                        6, 2, 6
                        }, 3);
                    g.drawPolyline(new int[] {
                        2, 2, 14, 14
                        }, new int[] {
                        10, 14, 14, 10
                        }, 4);
                }
                case "Change workspace" -> g.drawPolygon(new int[] {
                    1, 6, 8, 15, 15, 1
                    },
                    new int[] {
                    3, 3, 5, 5, 13, 13
                    }, 6);
                case "Script editor" -> {
                    g.drawPolyline(new int[] {
                        4, 1, 4
                        }, new int[] {
                        4, 8, 12
                        }, 3);
                    g.drawPolyline(new int[] {
                        12, 15, 12
                        }, new int[] {
                        4, 8, 12
                        }, 3);
                    g.drawLine(9, 2, 7, 14);
                }
                case "New project" -> {
                    g.drawLine(2, 8, 14, 8);
                    g.drawLine(8, 2, 8, 14);
                }
                case "Open studio" -> {
                    g.drawLine(1, 8, 14, 8);
                    g.drawPolyline(new int[] {
                        9, 14, 9
                        }, new int[] {
                        3, 8, 13
                        }, 3);
                }
            }
            g.dispose();
        }
    }

    static Icon action(String name) {
        return switch (name) {
            case "Save", "Play", "Stop", "Rewind", "Undo", "Redo", "Export 24-bit WAV",
            "Change workspace", "New project", "Script editor", "Open studio" -> new Glyph(name, 14);
            default -> null;
        };
    }

    static Image icon(int size) {
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        new Glyph("logo", size).paintIcon(null, g, 0, 0);
        g.dispose();
        return image;
    }

    static JLabel brand(int size) {
        JLabel logo = label("RaveOS", size, TEXT);
        logo.setIcon(new Glyph("logo", size+7));
        logo.setIconTextGap(10);
        return logo;
    }

    static JPanel banner() {
        return new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics source) {
                Graphics2D g = graphics(source);
                int w = getWidth(), h = getHeight();
                g.setPaint(new GradientPaint(0, 0, PANEL, w, 0, new Color(0x192B37)));
                g.fillRoundRect(0, 0, w, h, 24, 24);
                int start = w/3, end = w-190;
                for (int i = 0; i<26; i++) {
                    var line = new java.awt.geom.Path2D.Double();
                    double t = i/25.;
                    for (int x = start; x<end; x += 2) {
                        double u = (x-start)/(double)(end-start);
                        double y = h*(.5+Math.sin(Math.PI*u)*(.28*Math.sin(11*u+2*t)+.34*(t-.5)));
                        if (x == start) line.moveTo(x, y);
                        else line.lineTo(x, y);
                    }
                    g.setPaint(new GradientPaint(start, 0, new Color(0x706EFF), end, 0, LIME));
                    g.draw(line);
                }
                g.dispose();
            }
        };
    }

    record Cover(int seed) implements Icon {
        public int getIconWidth() {
            return 36;
        }
        public int getIconHeight() {
            return 36;
        }
        public void paintIcon(Component c, Graphics source, int x, int y) {
            Graphics2D g = graphics(source);
            g.translate(x, y);
            Color tint = COLORS[Math.floorMod(seed, COLORS.length)];
            g.setPaint(new GradientPaint(0, 0, tint, 36, 36, tint.darker().darker()));
            g.fillRoundRect(0, 0, 36, 36, 10, 10);
            g.setColor(BG);
            for (int i = 0; i<9; i++) {
                int h = 2+((seed >>> (i*3))&7);
                g.fillRoundRect(5+3*i, 18-h, 2, h*2, 2, 2);
            }
            g.dispose();
        }
    }

    static void projects(JTable table) {
        table.setRowHeight(60);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension());
        table.setSelectionBackground(SELECTION);
        table.putClientProperty("FlatLaf.style", "selectionInactiveBackground: #1D403F");
        table.getTableHeader().setFont(font(Font.BOLD, 12));
        table.getTableHeader().setForeground(DIM);
        var header = new DefaultTableCellRenderer();
        header.setBackground(INPUT);
        header.setForeground(DIM);
        header.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 0));
        table.getTableHeader().setDefaultRenderer((t, v, selected, focus, row, column) -> {
            header.setText(String.valueOf(v));
            header.setFont(font(Font.BOLD, 12));
            return header;
            });
        for (int col = 0; col<table.getColumnCount(); col++) {
            table.getColumnModel().getColumn(col).setCellRenderer(new DefaultTableCellRenderer() {
                @Override public Component getTableCellRendererComponent(JTable t, Object v,
                    boolean selected, boolean focus, int row, int column) {
                    super.getTableCellRendererComponent(t, v, selected, focus, row, column);
                    setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 8));
                    setIcon(column == 0?new Cover(String.valueOf(v).hashCode()):null);
                    setIconTextGap(14);
                    setFont(font(column == 0?Font.BOLD:Font.PLAIN, column == 0?14:13));
                    setForeground(selected && column == 0?LIME:column == 0?TEXT:DIM);
                    setBackground(selected?SELECTION:row%2 == 0?PANEL:new Color(0x1B212C));
                    setToolTipText(String.valueOf(v));
                    return this;
                }
                });
        }
    }
}
