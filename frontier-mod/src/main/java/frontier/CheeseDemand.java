package frontier;

import static frontier.Territory.require;

/** Outstanding portions only. A reserve is a floor, never a request to discard excess food. */
record CheeseDemand(int kitchen,int personal,int goal) {
    enum Next { WAIT, KITCHEN_STOCK, KITCHEN_CUT, PERSONAL_STOCK, PERSONAL_CUT, RESERVE_CUT }
    static final CheeseDemand EMPTY=new CheeseDemand(0,0,0);
    CheeseDemand {
        require(valid(kitchen) && valid(personal) && valid(goal),"Количество порций должно быть от 0 до 4");
    }
    private static boolean valid(int n) {return n>=0 && n<=4;}

    Next next(int stock,int remaining,boolean mature,boolean blocked) {
        require(valid(stock) && valid(remaining),"Проверьте запас и остаток головки");
        boolean cut=mature && remaining>0;
        if (blocked) return Next.WAIT;
        if (kitchen>0) return stock>0?Next.KITCHEN_STOCK:cut?Next.KITCHEN_CUT:Next.WAIT;
        if (personal>0) return stock>0?Next.PERSONAL_STOCK:cut?Next.PERSONAL_CUT:Next.WAIT;
        return stock<goal && cut?Next.RESERVE_CUT:Next.WAIT;
    }

    CheeseDemand edit(int choice) {
        if (choice>=10 && choice<=14) return new CheeseDemand(kitchen,personal,choice-10);
        if (choice>=20 && choice<=24) {
            require((personal==0)==(choice>20),"Сверьте остаток личного заказа");
            return new CheeseDemand(kitchen,choice-20,goal);
        }
        require(choice>=30 && choice<=34 && (kitchen==0)==(choice>30),"Сверьте остаток заказа кухни");
        return new CheeseDemand(choice-30,personal,goal);
    }
    CheeseDemand served(boolean toKitchen) {
        return toKitchen?new CheeseDemand(kitchen-1,personal,goal):new CheeseDemand(kitchen,personal-1,goal);
    }
}
