package com.github.haoling.mctowndash.client;

import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

/** 縦に並べる 1 行。 */
abstract class Row {
    static final int WHITE = 0xFFFFFFFF;
    static final int GRAY = 0xFFA8A8A8;

    /** ホバーで出すもの。はみ出して描くので、一覧を描き終えてから画面がまとめて出す。 */
    static final class Hover {
        ItemStack stack = ItemStack.EMPTY;
        List<Component> lines = List.of();
    }

    Runnable click;

    abstract int height();

    abstract void render(GuiGraphics g, Font font, int x, int y, int w, int mx, int my, boolean over, Hover hover);

    Row onClick(Runnable action) {
        click = action;
        return this;
    }

    /** 押された。x は行の左端から。 */
    boolean press(Font font, double x, int w) {
        if (click == null) {
            return false;
        }
        click.run();
        return true;
    }

    /** 乗せたときに、品物の説明（素材など）も出す。 */
    Row withStacks(List<ItemStack> stacks) {
        Row inner = this;
        return new Row() {
            @Override
            int height() {
                return inner.height();
            }

            @Override
            boolean press(Font f, double x, int w) {
                return inner.press(f, x, w);
            }

            @Override
            void render(GuiGraphics g, Font f, int x, int y, int w, int mx, int my, boolean over, Hover hover) {
                inner.render(g, f, x, y, w, mx, my, over, hover);
                if (over) {
                    hover.stack = Icon.cycle(stacks);
                }
            }
        };
    }

    /** 材料の依頼を、段の深さだけ右へずらす。 */
    Row indent(int by) {
        Row inner = this;
        return new Row() {
            @Override
            int height() {
                return inner.height();
            }

            @Override
            boolean press(Font f, double x, int w) {
                return x >= by && inner.press(f, x - by, w - by);
            }

            @Override
            void render(GuiGraphics g, Font f, int x, int y, int w, int mx, int my, boolean over, Hover hover) {
                inner.render(g, f, x + by, y, w - by, mx, my, over && mx >= x + by, hover);
            }
        };
    }

    /** 右端に押しボタンを付ける。ボタンの外は、もとの行のまま。 */
    Row withButton(Component label, int color, List<Component> tip, Runnable action) {
        Row inner = this;
        return new Row() {
            private int buttonWidth(Font f) {
                return f.width(label) + 10;
            }

            @Override
            int height() {
                return inner.height();
            }

            @Override
            boolean press(Font f, double x, int w) {
                if (x >= w - buttonWidth(f)) {
                    action.run();
                    return true;
                }
                return inner.press(f, x, w - buttonWidth(f) - 2);
            }

            @Override
            void render(GuiGraphics g, Font f, int x, int y, int w, int mx, int my, boolean over, Hover hover) {
                int bw = buttonWidth(f);
                int bx = x + w - bw;
                boolean onButton = over && mx >= bx;
                inner.render(g, f, x, y, w - bw - 2, mx, my, over && !onButton, hover);
                g.fill(bx, y, x + w, y + height() - 1, onButton ? 0x60FFFFFF : 0x38FFFFFF);
                g.renderOutline(bx, y, bw, height() - 1, color);
                g.drawString(f, label, bx + 5, y + (height() - 9) / 2, color);
                if (onButton) {
                    hover.lines = tip;
                }
            }
        };
    }

    static void clipped(GuiGraphics g, Font font, Component text, int x, int y, int w, int color) {
        if (font.width(text) <= w) {
            g.drawString(font, text, x, y, color);
        } else {
            String dots = "…";
            var cut = font.substrByWidth(text, Math.max(0, w - font.width(dots)));
            g.drawString(font, Language.getInstance().getVisualOrder(cut), x, y, color);
            g.drawString(font, dots, x + font.width(cut), y, color);
        }
    }

    /** 見出し。 */
    static Row title(Component text) {
        return new Row() {
            @Override
            int height() {
                return 16;
            }

            @Override
            void render(GuiGraphics g, Font f, int x, int y, int w, int mx, int my, boolean over, Hover hover) {
                g.drawString(f, text, x, y + 5, 0xFFFFD37A);
                g.fill(x, y + 14, x + w, y + 15, 0x60FFD37A);
            }
        };
    }

    /** 折り返す文章。 */
    static Row text(Font font, Component text, int width, int color) {
        List<FormattedCharSequence> lines = font.split(text, Math.max(20, width));
        return new Row() {
            @Override
            int height() {
                return lines.size() * 10 + 2;
            }

            @Override
            void render(GuiGraphics g, Font f, int x, int y, int w, int mx, int my, boolean over, Hover hover) {
                for (int i = 0; i < lines.size(); i++) {
                    g.drawString(f, lines.get(i), x, y + 1 + i * 10, color);
                }
            }
        };
    }

    /** アイコン、名前、右寄せの短い文、下の段の説明。 */
    static Row entry(Icon icon, Component name, Component right, int rightColor, Component sub, List<Component> tip) {
        return new Row() {
            @Override
            int height() {
                return 24;
            }

            @Override
            void render(GuiGraphics g, Font f, int x, int y, int w, int mx, int my, boolean over, Hover hover) {
                g.fill(x, y, x + w, y + 23, over && click != null ? 0x50FFFFFF : 0x28FFFFFF);
                icon.draw(g, x + 3, y + 3, 16);
                int rightWidth = Math.min(f.width(right), w / 2);
                clipped(g, f, name, x + 23, y + 3, w - 30 - rightWidth, WHITE);
                clipped(g, f, right, x + w - 4 - rightWidth, y + 3, rightWidth, rightColor);
                clipped(g, f, sub, x + 23, y + 13, w - 27, GRAY);
                if (over) {
                    hover.lines = tip;
                }
            }
        };
    }

    record Stock(ItemStack stack, int count) {}

    /** 品物を格子に並べる。 */
    static Row items(List<Stock> items, int width) {
        int columns = Math.max(1, width / 18);
        return new Row() {
            @Override
            int height() {
                return (items.size() + columns - 1) / columns * 18 + 2;
            }

            @Override
            void render(GuiGraphics g, Font f, int x, int y, int w, int mx, int my, boolean over, Hover hover) {
                for (int i = 0; i < items.size(); i++) {
                    int ix = x + i % columns * 18;
                    int iy = y + i / columns * 18;
                    Stock s = items.get(i);
                    g.fill(ix, iy, ix + 17, iy + 17, 0x40000000);
                    g.renderItem(s.stack(), ix, iy);
                    g.renderItemDecorations(f, s.stack(), ix, iy, s.count() == 1 ? null : shorten(s.count()));
                    if (over && mx >= ix && mx < ix + 18 && my >= iy && my < iy + 18) {
                        hover.stack = s.stack().copyWithCount(s.count());
                    }
                }
            }
        };
    }

    private static String shorten(int n) {
        return n < 1000 ? String.valueOf(n) : n / 1000 + "k";
    }
}
