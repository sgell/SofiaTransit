package bg.sofiatransit

import android.app.Application
import bg.sofiatransit.data.Repository

class App : Application() {
    val repository: Repository by lazy { Repository(this) }

    override fun onCreate() {
        super.onCreate()
        repository // start opening / importing data early
    }
}
