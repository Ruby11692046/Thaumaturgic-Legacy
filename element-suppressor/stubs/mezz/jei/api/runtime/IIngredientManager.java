package mezz.jei.api.runtime;
import java.util.Collection;
import mezz.jei.api.ingredients.IIngredientType;
public interface IIngredientManager {
    <T> void removeIngredientsAtRuntime(IIngredientType<T> type, Collection<T> ingredients);
}
