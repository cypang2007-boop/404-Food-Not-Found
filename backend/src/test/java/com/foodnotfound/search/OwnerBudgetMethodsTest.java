package com.foodnotfound.search;

import com.foodnotfound.model.MenuItem;
import com.foodnotfound.exception.InvalidBudgetInputException;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The owner's direct decision tables, enabled after the three methods are written. */
@Disabled("TODO(owner): implement the three budget methods")
class OwnerBudgetMethodsTest {
    @Test
    void ranges() {
        int[][] cases = {{800,1500,1500},{1500,2500,1500},{1500,1500,1500},
                {1501,2500,1500},{800,2600,3100},{-1,-1,1500}};
        RangeStatus[] expected = {RangeStatus.FULL_RANGE,RangeStatus.SOME_AFFORDABLE,
                RangeStatus.FULL_RANGE,RangeStatus.OVER_BUDGET,RangeStatus.FULL_RANGE,RangeStatus.UNKNOWN};
        for (int i = 0; i < cases.length; i++)
            assertEquals(expected[i], BudgetCompatibility.classifyRange(cases[i][0],cases[i][1],cases[i][2]));
        assertThrows(InvalidBudgetInputException.class, () -> BudgetCompatibility.classifyRange(2000,1000,1500));
        assertThrows(InvalidBudgetInputException.class, () -> BudgetCompatibility.classifyRange(800,1500,0));
    }

    @Test
    void tiers() {
        int[][] cases = {{20,20,100,50},{12,20,100,50},{10,20,100,50},
                {9,20,100,50},{2,20,100,50},{0,20,100,50},{0,0,100,50},
                {1000000000,2000000000,100,50},{9,10,90,40},{4,10,90,40},{3,10,90,40}};
        BudgetTier[] expected = {BudgetTier.FULL_MATCH,BudgetTier.STRONG_MATCH,BudgetTier.STRONG_MATCH,
                BudgetTier.LIMITED_MATCH,BudgetTier.LIMITED_MATCH,BudgetTier.NO_RECORDED_MATCH,
                BudgetTier.UNKNOWN,BudgetTier.STRONG_MATCH,BudgetTier.FULL_MATCH,
                BudgetTier.STRONG_MATCH,BudgetTier.LIMITED_MATCH};
        for (int i = 0; i < cases.length; i++)
            assertEquals(expected[i],BudgetCompatibility.tierFor(cases[i][0],cases[i][1],cases[i][2],cases[i][3]));
        int[][] invalid = {{1,0},{-1,5},{6,5}};
        for (int i = 0; i < invalid.length; i++) {
            int affordable = invalid[i][0], total = invalid[i][1];
            assertThrows(InvalidBudgetInputException.class, () -> BudgetCompatibility.tierFor(affordable,total,100,50));
        }
    }

    @Test
    void portions() {
        MenuItem[] variants = {item("SNACK_SIZE",500,false,"","LABELLED_ON_MENU"),
                item("STANDARD_SINGLE",900,false,"","LABELLED_ON_MENU"),
                item("SHARING",2000,false,"2","LABELLED_ON_MENU")};
        assertEquals(1,MealPortionSelector.selectSuitablePortion(variants,3));
        assertEquals(1,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("STANDARD_SINGLE",1100,false,"","LABELLED_ON_MENU"),
                item("STANDARD_SINGLE",900,false,"","LABELLED_ON_MENU")},2));
        assertEquals(0,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("STANDARD_SINGLE",900,false,"","LABELLED_ON_MENU"),
                item("STANDARD_SINGLE",900,false,"","LABELLED_ON_MENU")},2));
        assertEquals(-1,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("UNKNOWN",700,false,"","NONE")},1));
        assertEquals(-1,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("STANDARD_SINGLE",600,true,"","LABELLED_ON_MENU")},1));
        assertEquals(0,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("STANDARD_SINGLE",400,false,"","LABELLED_ON_MENU")},1));
        assertEquals(-1,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("SHARING",5800,false,"4","LABELLED_ON_MENU")},1));
        assertEquals(-1,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("STANDARD_SINGLE",1500,false,"2","LABELLED_ON_MENU")},1));
        assertEquals(-1,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("STANDARD_SINGLE",800,false,"","NONE")},1));
        assertEquals(-1,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("SHARING",8800,false,"","LABELLED_ON_MENU")},1));
        assertEquals(0,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("STANDARD_SINGLE",1400,false,"1","LABELLED_ON_MENU")},1));
        assertEquals(0,MealPortionSelector.selectSuitablePortion(new MenuItem[]{
                item("STANDARD_SINGLE",400,false,"","LABELLED_ON_MENU")},1));
        assertEquals(-1,MealPortionSelector.selectSuitablePortion(new MenuItem[0],0));
        assertThrows(InvalidBudgetInputException.class, () -> MealPortionSelector.selectSuitablePortion(null,0));
        assertThrows(InvalidBudgetInputException.class, () -> MealPortionSelector.selectSuitablePortion(variants,-1));
        assertThrows(InvalidBudgetInputException.class, () -> MealPortionSelector.selectSuitablePortion(variants,4));
    }

    private static MenuItem item(String portion,int price,boolean promo,String serves,String evidence) {
        return new MenuItem("I","T90001","D","Dish","","MAIN","",portion,evidence,serves,
                price,promo,"","OUTLET","","MENU","","","2026-12-01","T");
    }
}
