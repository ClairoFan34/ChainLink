package dev.chainlink.compat;

import dev.chainlink.mixin.SelectionListAccessor;
import net.minecraft.client.gui.components.AbstractSelectionList;

import java.util.List;
import java.util.function.Predicate;

/** Chain Link's rows at the top of one of Minecraft's lists, which no longer lets others change what's in it. */
public final class Rows {
    private Rows() {}

    /** Replaces the rows that are {@code ours}. The list's own rows stay as they are, with their icons. */
    @SuppressWarnings("unchecked")
    public static <E> void put(AbstractSelectionList<?> list, Predicate<E> ours, List<? extends E> wanted) {
        SelectionListAccessor access = (SelectionListAccessor) list;
        List<Object> rows = access.chainlink$rows();
        rows.removeIf(row -> ours.test((E) row));
        rows.addAll(0, wanted);
        for (E row : wanted) ((RowAccess) row).chainlink$setHeight(access.chainlink$rowHeight());
        access.chainlink$reposition();
        list.refreshScrollAmount();
    }

    /** Rows whose height can be set without knowing which list they are for. */
    public interface RowAccess {
        void chainlink$setHeight(int height);
    }
}
