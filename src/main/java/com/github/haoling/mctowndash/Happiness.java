package com.github.haoling.mctowndash;

import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.entity.citizen.citizenhandlers.ICitizenHappinessHandler;
import com.minecolonies.api.entity.citizen.happiness.ExpirationBasedHappinessModifier;
import com.minecolonies.api.entity.citizen.happiness.IHappinessModifier;
import com.minecolonies.api.entity.citizen.happiness.ITimeBasedHappinessModifier;
import com.minecolonies.api.research.util.ResearchConstants;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 幸福度の内訳。
 *
 * <p>MineColonies の幸福度は「係数 1 以外の要因の、重み付き平均 × 10（上限 10）」なので、係数 1 からのずれを点数に直すと、 10 点からの足し引きになる。
 */
final class Happiness {
    /** 研究の効果は住民の要因の外で掛かるので、別の要因として出す。 */
    static final String RESEARCH = "research";

    /**
     * @param points 10 点からの増減。
     * @param days 続いている日数。期限のある要因では残りの日数。
     * @param expires 期限のある要因か。
     */
    record Factor(String id, double value, double weight, double points, int days, boolean expires) {}

    private Happiness() {}

    /** 差し引きのある要因だけ。下げているものが先。 */
    static List<Factor> of(IColony colony, ICitizenData citizen) {
        ICitizenHappinessHandler handler = citizen.getCitizenHappinessHandler();
        List<Factor> raw = new ArrayList<>();
        double total = 0;
        for (String id : handler.getModifiers()) {
            IHappinessModifier m = handler.getModifier(id);
            double value = m.getFactor(citizen);
            if (value != 1.0) {
                boolean expires = m instanceof ExpirationBasedHappinessModifier;
                int days = m instanceof ITimeBasedHappinessModifier t ? t.getDays() : 0;
                raw.add(new Factor(id, value, m.getWeight(), 0, days, expires));
                total += m.getWeight();
            }
        }
        List<Factor> out = new ArrayList<>();
        double sum = 10;
        for (Factor f : raw) {
            double points = 10 * f.weight() * (f.value() - 1) / total;
            sum += points;
            out.add(new Factor(f.id(), f.value(), f.weight(), points, f.days(), f.expires()));
        }
        double research =
                colony.getResearchManager().getResearchEffects().getEffectStrength(ResearchConstants.HAPPINESS);
        if (research > 0 && !raw.isEmpty()) {
            out.add(new Factor(RESEARCH, 1 + research, 0, sum * research, 0, false));
        }
        out.sort(Comparator.comparingDouble(Factor::points));
        return out;
    }
}
