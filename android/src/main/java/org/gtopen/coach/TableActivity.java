package org.gtopen.coach;

import android.content.Intent;

public final class TableActivity extends Pane {
    @Override public void changed() {
        heading("Practice table",session.replaying()?"REPLAY":"NLH  /  MTT");
        table(body);
        if (!session.replaying()) {
            text(body,"You’re on the button. The big blind calls raises, then checks or leads. Amounts are in big blinds. + shows the chips you put in now.",14,DIM,false);
            space(body,14);
            button(group(body,true,0),"New hand",false,session::deal);
        }
        space(body,10);
        button(group(body,true,0),"Back to one pane",false,()->{
            finish();
            startActivity(new Intent(this,CoachActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        });
    }
    @Override public void advice() {}
}
